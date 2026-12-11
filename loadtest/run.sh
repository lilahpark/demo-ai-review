#!/usr/bin/env bash
# 부하 측정 실행기: 모드마다 앱을 새로 띄우고 → k6 부하 → 지표 수집 → 앱 종료 를 반복한다.
# (방식 A 는 측정 후 삭제했다. 2026-12-11 측정은 커밋 b1cbb1a 에서 b,a 를 번갈아 3회씩 실행했다)
#
# 사용 예:
#   loadtest/run.sh                          # b 를 3회 (각 60초). a 는 커밋 b1cbb1a 에서만 측정 가능
#   RUNS=1 DURATION_S=10 loadtest/run.sh     # 스모크 (도구 동작 확인용 — 숫자는 기록하지 않는다)
#
# 환경 변수: RUNS(3) MODES("b a") DURATION_S(60) VUS(50) WAVE_SECONDS(3) NEW_RATIO(0.3) SLEEP_MS(0) PORT(8080)
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$PWD"
RUNS="${RUNS:-3}"
MODES="${MODES:-b}"   # 방식 A 코드는 삭제됨 (a 는 커밋 b1cbb1a 에서만 측정 가능)
DURATION_S="${DURATION_S:-60}"
VUS="${VUS:-50}"
WAVE_SECONDS="${WAVE_SECONDS:-3}"
NEW_RATIO="${NEW_RATIO:-0.3}"
SLEEP_MS="${SLEEP_MS:-0}"
PORT="${PORT:-8080}"
BASE_URL="http://localhost:${PORT}"
QUEUE_SIZE=100
MAX_GROUPS_ALLOWED=50       # 원인 수가 이 값을 넘으면 큐 거부(PENDING)가 결과를 흐릴 수 있어 시작하지 않는다

STAMP="$(date +%Y%m%d-%H%M%S)"
OUT_ROOT="$ROOT/loadtest/results/$STAMP"
APP_PID=""

die() { echo "ERROR: $*" >&2; exit 1; }
cleanup() { if [ -n "$APP_PID" ] && kill -0 "$APP_PID" 2>/dev/null; then kill "$APP_PID" 2>/dev/null || true; wait "$APP_PID" 2>/dev/null || true; fi; }
trap cleanup EXIT

# ── 사전 점검 ───────────────────────────────────────────────
command -v k6 >/dev/null     || die "k6 가 없습니다 (brew install k6)"
command -v docker >/dev/null || die "docker 가 없습니다"
command -v java >/dev/null   || die "java 가 없습니다"
[ -f aimonitor/.env ] || die "aimonitor/.env 가 없습니다 (.env.example 참고)"
[ "$(docker inspect -f '{{.State.Health.Status}}' mysql 2>/dev/null)" = "healthy" ] || die "mysql 컨테이너가 healthy 가 아닙니다 (cd aimonitor && docker compose up -d mysql)"
if lsof -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then die "포트 $PORT 를 이미 쓰고 있습니다"; fi

# 웨이브 번호 = floor(경과 시간 / WAVE_SECONDS). setup() 이 시나리오 시작보다 먼저 시간을 재므로 경과가 DURATION_S 를 조금 넘을 수 있어
# 번호는 0 ~ floor(DURATION_S / WAVE_SECONDS) 까지 (= floor(D/W)+1 개) 나올 수 있다. 기존 5 개 + 웨이브 수가 원인 수의 상한이다.
EXPECTED_GROUPS=$(( 5 + DURATION_S / WAVE_SECONDS + 1 ))
if [ "$EXPECTED_GROUPS" -gt "$MAX_GROUPS_ALLOWED" ]; then
  die "예상 원인 수 ${EXPECTED_GROUPS} > ${MAX_GROUPS_ALLOWED} (분석 큐 ${QUEUE_SIZE} 대비 여유가 부족합니다). DURATION_S 를 줄이거나 WAVE_SECONDS 를 늘리세요"
fi

set -a; . aimonitor/.env; set +a
unset CLAUDE_API_KEY || true      # 어떤 경우에도 실제 Claude 를 호출하지 않는다 (비용 0원)
unset SLACK_WEBHOOK_URL || true   # .env 에 있어도 쓰지 않는다. 측정 중에는 Slack 으로 나가지 않는다 (아래에서 SLACK_ENABLED=false 도 강제)

mysql_q() {
  docker exec -e MYSQL_PWD="$DB_PASSWORD" mysql mysql -u "$DB_USERNAME" -D "$DB_NAME" -N -B -e "$1" 2>&1 | grep -v "Using a password" || true
}
prom() {   # $1 = 메트릭 이름 → 값 (없으면 빈 문자열)
  curl -s "$BASE_URL/actuator/prometheus" | grep -E "^$1(\{| )" | head -1 | awk '{print $NF}' || true
}

echo "== 빌드"
./gradlew bootJar --no-daemon -q 2>&1 | grep -v "Sharing is only" || true
JAR="$(ls build/libs/*.jar | grep -v -- '-plain' | head -1)"
[ -n "$JAR" ] || die "bootJar 결과를 찾을 수 없습니다"

mkdir -p "$OUT_ROOT"
echo "결과 폴더: ${OUT_ROOT#$ROOT/}"
echo "설정: VUS=$VUS DURATION_S=$DURATION_S WAVE_SECONDS=$WAVE_SECONDS NEW_RATIO=$NEW_RATIO SLEEP_MS=$SLEEP_MS 예상 원인 수 ≤ $EXPECTED_GROUPS"

run_one() {   # $1=mode $2=run번호
  local mode="$1" n="$2"
  local dir="$OUT_ROOT/${mode}-${n}"
  mkdir -p "$dir"
  echo "-- [mode=$mode run=$n] 시작"

  mysql_q "TRUNCATE TABLE error_group" >/dev/null

  ANALYZER_TYPE=fake ANALYZER_FAKE_DELAY_MS=0 SLACK_ENABLED=false \
    java -jar "$JAR" --server.port="$PORT" --logging.config="file:$ROOT/loadtest/logback-loadtest.xml" \
    > "$dir/app.log" 2>&1 &
  APP_PID=$!
  local ready=0
  for _ in $(seq 1 60); do
    if curl -s "$BASE_URL/actuator/health" 2>/dev/null | grep -q '"UP"'; then ready=1; break; fi
    kill -0 "$APP_PID" 2>/dev/null || break
    sleep 2
  done
  [ "$ready" = 1 ] || { tail -20 "$dir/app.log" >&2; die "앱이 기동하지 않았습니다 ($dir/app.log)"; }

  k6 run --quiet \
    -e BASE_URL="$BASE_URL" -e DURATION_S="$DURATION_S" -e VUS="$VUS" -e WAVE_SECONDS="$WAVE_SECONDS" \
    -e NEW_RATIO="$NEW_RATIO" -e SLEEP_MS="$SLEEP_MS" -e OUT="$dir/k6-summary.json" \
    loadtest/errors.js > "$dir/k6.log" 2>&1

  # 마무리 대기: PENDING 이 없고 호출 카운터가 3초 연속 변하지 않을 때까지 (최대 30초)
  local last="" stable=0 pending
  for _ in $(seq 1 30); do
    pending="$(mysql_q "SELECT COUNT(*) FROM error_group WHERE analysis_status='PENDING'")"
    cur="$(prom llm_analysis_calls_total)"
    if [ "$pending" = "0" ] && [ "$cur" = "$last" ]; then stable=$((stable+1)); else stable=0; fi
    last="$cur"
    [ "$stable" -ge 3 ] && break
    sleep 1
  done

  local calls failures conflicts groups pend done_ failed rejected
  calls="$(prom llm_analysis_calls_total)"
  failures="$(prom llm_analysis_failures_total)"
  conflicts="$(prom error_collect_conflicts_total)"
  groups="$(mysql_q "SELECT COUNT(*) FROM error_group")"
  pend="$(mysql_q "SELECT COUNT(*) FROM error_group WHERE analysis_status='PENDING'")"
  done_="$(mysql_q "SELECT COUNT(*) FROM error_group WHERE analysis_status='DONE'")"
  failed="$(mysql_q "SELECT COUNT(*) FROM error_group WHERE analysis_status='FAILED'")"
  rejected="$(grep -c "분석 큐가 가득" "$dir/app.log" || true)"
  local deadlocks
  deadlocks="$(grep -c "Deadlock found" "$dir/app.log" || true)"

  cleanup; APP_PID=""

  python3 - "$dir" "$mode" "$n" "$calls" "$failures" "$conflicts" "$groups" "$pend" "$done_" "$failed" "$rejected" "$deadlocks" "$EXPECTED_GROUPS" "$STAMP" <<'PY'
import json, os, platform, subprocess, sys
d, mode, n, calls, failures, conflicts, groups, pend, done, failed, rejected, deadlocks, expected, stamp = sys.argv[1:]
def num(x):
    try: return float(x) if '.' in x else int(x)
    except Exception: return None
k6 = json.load(open(os.path.join(d, 'k6-summary.json'), encoding='utf-8'))
calls, groups, pend = num(calls), num(groups), num(pend)
analyzed = None if groups is None or pend is None else groups - pend          # 분석이 시도된 원인 수 (PENDING 이 아닌 행)
dup = None if calls is None or analyzed is None else calls - analyzed          # 중복 호출 수
reasons = []
if pend not in (0, None): reasons.append(f"PENDING {pend}건 남음 (분석 큐 거부 또는 미완료)")
if num(rejected): reasons.append(f"분석 큐 거부 경고 {rejected}회")
if groups is not None and groups > int(expected): reasons.append(f"원인 그룹 수 {groups} > 예상 최대 {expected}")
if not k6.get('requests'): reasons.append("k6 요청 수 0")
try: cpus = int(subprocess.check_output(['sysctl', '-n', 'hw.ncpu']).decode().strip())
except Exception: cpus = None
res = {
    'run_id': stamp, 'mode': mode, 'run': int(n),
    'valid': not reasons, 'invalid_reasons': reasons,
    'k6': {**k6, 'success_rate': None if k6.get('failed_rate') is None else 1 - k6['failed_rate']},
    'app': {'llm_calls': calls, 'llm_failures': num(failures), 'conflicts_a': num(conflicts),
            'queue_rejected_warnings': num(rejected), 'deadlock_log_lines': num(deadlocks)},
    'db': {'groups': groups, 'pending': pend, 'done': num(done), 'failed': num(failed)},
    'derived': {'analyzed_groups': analyzed, 'duplicate_calls': dup},
    'env': {'cpus': cpus, 'os': platform.platform(), 'k6': subprocess.check_output(['k6', 'version']).decode().strip(),
            'java': subprocess.run(['java', '-version'], capture_output=True, text=True).stderr.splitlines()[0]},
}
json.dump(res, open(os.path.join(d, 'result.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
f = lambda v, s='': '-' if v is None else f"{v:.1f}{s}" if isinstance(v, float) else f"{v}{s}"
print(f"   요청 {f(k6.get('requests'))} | 실패율 {f(None if k6.get('failed_rate') is None else k6['failed_rate']*100, '%')} (5xx {f(k6.get('status_5xx'))}) "
      f"| p95 {f(k6.get('p95_all_ms'), 'ms')} | LLM 호출 {f(calls)} | 그룹 {f(groups)} | 중복 호출 {f(dup)} | 충돌(A) {f(num(conflicts))} "
      f"| {'유효' if not reasons else '무효: ' + '; '.join(reasons)}")
PY
}

for r in $(seq 1 "$RUNS"); do
  for m in $MODES; do
    if [ "$m" = "a" ] && ! grep -rq "CheckThenActErrorGroupStore" src/main 2>/dev/null; then die "방식 A 코드가 없습니다 (커밋 b1cbb1a 에서만 측정 가능)"; fi
    run_one "$m" "$r"
  done
done

mysql_q "TRUNCATE TABLE error_group" >/dev/null
echo "== 완료: ${OUT_ROOT#$ROOT/}"
