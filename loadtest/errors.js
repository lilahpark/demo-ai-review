// POST /api/errors 부하 시나리오 (방식 A/B 동시성 비교용)
//  - 동시 사용자 VUS 명, DURATION 동안 대기 없이 연속 요청 (SLEEP_MS 로 조절 가능, 기본 0)
//  - 기존 원인 5종 + "처음 보는 원인": WAVE_SECONDS 마다 새 원인 1개를 만들고, 그 구간 동안 모든 VU 가 같은 새 원인을 보낸다
//    → 새 원인이 처음 나오는 순간에 요청이 몰려 "새 원인 판정" 경쟁이 생긴다.
//  - 원인 수 ≤ 5 + floor(DURATION / WAVE_SECONDS) + 1 (경과가 DURATION 을 조금 넘을 수 있어 마지막 웨이브가 하나 더 생길 수 있다). 분석 큐(100)보다 충분히 적게 유지해야 한다 (run.sh 가 검사).
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const DURATION_S = Number(__ENV.DURATION_S || 60);
const VUS = Number(__ENV.VUS || 50);
const WAVE_SECONDS = Number(__ENV.WAVE_SECONDS || 3);
const NEW_RATIO = Number(__ENV.NEW_RATIO || 0.3);
const SLEEP_MS = Number(__ENV.SLEEP_MS || 0);
const OUT = __ENV.OUT || 'k6-summary.json';

export const options = {
  scenarios: {
    load: { executor: 'constant-vus', vus: VUS, duration: `${DURATION_S}s` },
  },
  discardResponseBodies: true,
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'max'],
  // 합격/불합격 기준이 아니다. 서브메트릭(성공한 요청만의 지연)을 요약에 만들기 위한, 항상 통과하는 조건.
  thresholds: {
    'http_req_duration': ['max>=0'],
    'http_req_duration{expected_response:true}': ['max>=0'],
  },
};

// 200 만 성공으로 본다 → 5xx 는 http_req_failed 로 집계된다.
http.setResponseCallback(http.expectedStatuses(200));

const status5xx = new Counter('status_5xx');
const statusOtherFailed = new Counter('status_other_failed');

// 기존 원인 5종 (각각 다른 예외 클래스 + 앱 프레임 위치)
const BASE_CAUSES = [
  { cls: 'java.lang.NullPointerException', owner: 'com.example.demo.order.OrderService', method: 'place', line: 42 },
  { cls: 'java.lang.IllegalStateException', owner: 'com.example.demo.stock.InventoryService', method: 'reserve', line: 77 },
  { cls: 'java.lang.RuntimeException', owner: 'com.example.demo.pay.PaymentRepository', method: 'save', line: 120 },
  { cls: 'java.lang.IllegalArgumentException', owner: 'com.example.demo.coupon.CouponService', method: 'apply', line: 31 },
  { cls: 'java.net.SocketTimeoutException', owner: 'com.example.demo.ship.ShippingClient', method: 'request', line: 58 },
];

function waveCause(wave) {
  return { cls: 'java.lang.RuntimeException', owner: `com.example.demo.wave.Wave${wave}Handler`, method: 'handle', line: 100 + wave };
}

function report(c) {
  const file = c.owner.split('.').pop() + '.java';
  const message = `처리 실패 - productId: PRD-${Math.floor(Math.random() * 100000)}`;   // 메시지는 fingerprint 에 영향 없음
  const stackTrace = `${c.cls}: ${message}\n`
    + `\tat ${c.owner}.${c.method}(${file}:${c.line})\n`
    + `\tat com.example.demo.ErrorTestController.burst(ErrorTestController.java:17)\n`
    + `\tat org.springframework.web.servlet.DispatcherServlet.doDispatch(DispatcherServlet.java:963)\n`;
  return JSON.stringify({ exceptionClass: c.cls, message, stackTrace });
}

export function setup() {
  return { start: Date.now() };
}

export default function (data) {
  const wave = Math.floor((Date.now() - data.start) / (WAVE_SECONDS * 1000));
  const useNew = Math.random() < NEW_RATIO;
  const cause = useNew ? waveCause(wave) : BASE_CAUSES[Math.floor(Math.random() * BASE_CAUSES.length)];

  const res = http.post(`${BASE_URL}/api/errors`, report(cause), {
    headers: { 'Content-Type': 'application/json' },
    tags: { cause: useNew ? 'new' : 'base' },
  });
  if (res.status >= 500) {
    status5xx.add(1);
  } else if (res.status !== 200) {
    statusOtherFailed.add(1);
  }
  if (SLEEP_MS > 0) {
    sleep(SLEEP_MS / 1000);
  }
}

// k6 요약 → 필요한 값만 뽑은 JSON (run.sh 가 읽는다). 원본 요약도 같이 저장한다.
export function handleSummary(data) {
  const pick = (name, key) => {
    const m = data.metrics[name];
    if (!m) return null;
    const v = m.values !== undefined ? m.values : m;
    return v[key] !== undefined ? v[key] : null;
  };
  const compact = {
    requests: pick('http_reqs', 'count'),
    failed_rate: pick('http_req_failed', 'rate'),
    status_5xx: pick('status_5xx', 'count') || 0,
    status_other_failed: pick('status_other_failed', 'count') || 0,
    p95_all_ms: pick('http_req_duration', 'p(95)'),
    p95_success_ms: pick('http_req_duration{expected_response:true}', 'p(95)'),
    avg_all_ms: pick('http_req_duration', 'avg'),
    max_all_ms: pick('http_req_duration', 'max'),
    params: { vus: VUS, duration_s: DURATION_S, wave_seconds: WAVE_SECONDS, new_ratio: NEW_RATIO, sleep_ms: SLEEP_MS },
  };
  return {
    [OUT]: JSON.stringify(compact, null, 2),
    [OUT.replace(/\.json$/, '') + '.raw.json']: JSON.stringify(data, null, 2),
  };
}
