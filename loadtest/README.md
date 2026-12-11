# 부하 테스트 (방식 A/B 동시성 비교, 원인 누락 비교)

> 방식 A 코드는 측정 후 삭제했다. 2026-12-11 측정은 커밋 `b1cbb1a` 에서 실행했고, 방식 A 를 다시 측정하려면 그 커밋을 체크아웃한다.
> 현재 `run.sh` 의 기본값은 방식 B 만 측정한다.

> 이 폴더의 도구로 측정한 결과는 프로젝트 루트 `README.md`의 측정 결과 절에만 기록한다.
> 도구 동작 확인용 스모크 실행(`DURATION_S=10` 등)의 숫자는 어디에도 기록하지 않는다.

## 1. 방식 A/B 부하 측정

```bash
cd aimonitor && docker compose up -d mysql && cd ..   # MySQL 기동 (healthy 여야 함)
loadtest/run.sh                                        # 방식 B 를 3회 (각 60초). b/a 비교는 b1cbb1a 에서 MODES="b a"
RUNS=1 DURATION_S=10 loadtest/run.sh                   # 스모크
```

- 시나리오 (`errors.js`): 동시 사용자 50명, 60초, 대기 없이 `POST /api/errors`. 기존 원인 5종 + 3초마다 새 원인 1개
  (그 3초 동안 모든 VU 가 같은 새 원인을 보내 "새 원인 판정" 경쟁을 만든다). 새 원인 30% / 기존 70%.
- 원인 수는 최대 `5 + floor(DURATION_S / WAVE_SECONDS) + 1` (기본 26). 경과 시간이 DURATION_S 를 조금 넘을 수 있어 마지막 웨이브가 하나 더 생길 수 있다. 분석 큐(100)보다 충분히 적게 유지하도록
  `run.sh` 가 50 을 넘으면 시작하지 않는다.
- 실행마다 앱을 새로 띄우고(`COLLECT_MODE=a|b`, 분석기는 항상 fake) 테이블을 비운다. 실제 Claude 는 호출하지 않는다.
- Slack 알림은 `run.sh`가 항상 끈다(`SLACK_ENABLED=false` 강제, `SLACK_WEBHOOK_URL` 해제). 부하 측정을 `slack.enabled=true`로 직접 돌리지 않는다.
- 로깅은 콘솔 전용(`logback-loadtest.xml`)이라 개발 Loki 로 가지 않고 알림도 발동하지 않는다.
- 결과: `loadtest/results/<시각>/<모드>-<회차>/result.json` (git 에는 올라가지 않음)

| 항목 | 출처 |
|---|---|
| 전체 요청 수, 성공률/실패율(5xx), p95 (전체 요청 / 성공한 요청만) | k6 |
| LLM 호출 수 | `llm_analysis_calls_total` |
| 원인 그룹 수 | `error_group` 행 수 |
| 중복 호출 수 | `llm_analysis_calls_total − (PENDING 이 아닌 행 수)` |
| 방식 A 충돌 카운터 | `error_collect_conflicts_total` |

각 실행은 `PENDING` 이 남았거나, 분석 큐 거부 경고가 있거나, 원인 그룹 수가 예상 최대치를 넘으면 `valid: false` 로 표시된다.

## 2. 기존 방식과의 "원인 누락" 비교

```bash
node loadtest/compare_truncation.js --kinds 5 --per-kind 6      # 앱이 떠 있어야 함 (분석기 fake)
node loadtest/compare_truncation.js --kinds 5 --per-kind 6 --skip-new   # 기존 방식 쪽만
```

- **n8n 규칙을 재현해 계산한 비교**이며, 실제 n8n 을 돌린 측정이 아니다.
- 기존 방식: `aimonitor/n8n/workflows/ai-error-analyzer.json` 에서 Query Loki 의 `limit`(50)과 Build Prompt 의 `jsCode`
  (줄을 `\n---\n` 으로 이어 붙이고 6,000자에서 자르기)를 읽어 **그 코드를 그대로 실행**한다.
  예외 헤더가 프롬프트에 온전히 보이는 종류를 "포함된 종류"로 센다.
- 새 방식: 같은 에러를 실행 중인 앱의 `POST /api/errors` 로 실제 전송해, 분석이 요청된 종류 수를 센다.
- 입력: `fixtures/burst-3kinds.log` (앱을 실제로 돌려 얻은 ERROR 로그 3건, 스택 포함 한 건 약 4.9KB).
  K 종류는 이 실제 로그를 틀로 예외 클래스/메시지/첫 앱 프레임만 바꿔 만든다 (나머지 스택은 실제 그대로).

## 한계 (측정 결과를 기록할 때 같이 적는다)

1. k6, 앱, MySQL 을 한 노트북에서 돌리므로 절대값이 아닌 방식 간 상대 비교로만 해석한다.
2. JVM 워밍업 없이 시작하므로 초반 지연이 두 방식에 똑같이 섞인다.
3. 새 원인과 기존 원인의 선택은 `Math.random()` 이라 실행마다 요청열이 완전히 같지는 않다.
4. 방식 A/B 측정은 요청 처리·중복 호출만 본다. 기존 n8n 방식과의 원인 누락 비교는 위 2번처럼
   n8n 규칙을 재현해 계산한 값으로 따로 하며, 실제 n8n 을 돌린 측정이 아니다.
