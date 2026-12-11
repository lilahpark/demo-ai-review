#!/usr/bin/env node
// 기존 방식(n8n)과 새 방식(원인별 묶기)의 "원인 누락" 비교.
//
// ※ 기존 방식은 실제 n8n 을 돌린 것이 아니라, 저장소의 워크플로우 JSON 에서 규칙을 가져와 재현해 계산한다.
//   - Query Loki 의 limit(=50) 과 Build Prompt 노드의 jsCode 를 JSON 에서 읽어, 그 코드를 그대로 실행한다
//     (규칙을 다시 옮겨 적지 않으므로 어긋나지 않는다).
//   - 로그 조회는 Loki 의 기본 정렬(최신순)·limit 로 흉내 낸다.
// ※ 새 방식은 같은 에러들을 실행 중인 앱의 POST /api/errors 로 실제 전송해 센다 (분석기는 fake 여야 한다).
//
// 입력 로그: loadtest/fixtures/burst-3kinds.log (앱을 실제로 돌려 얻은 ERROR 로그 3건, 스택 길이 ~4.9KB).
// K 종류는 이 실제 로그를 틀로 삼아, 예외 클래스/메시지/첫 앱 프레임만 바꿔 만든다
// (스프링 프레임 등 나머지 스택은 실제 그대로이므로 한 건의 길이가 실제와 같다).
//
// 사용: node loadtest/compare_truncation.js --kinds 5 --per-kind 6 [--base-url http://localhost:8080] [--skip-new] [--out file.json]

'use strict';
const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const WORKFLOW = path.join(ROOT, 'aimonitor/n8n/workflows/ai-error-analyzer.json');
const FIXTURE = path.join(__dirname, 'fixtures/burst-3kinds.log');

const EXCEPTION_CLASSES = [
  'java.lang.NullPointerException', 'java.lang.IllegalStateException', 'java.lang.RuntimeException',
  'java.lang.IllegalArgumentException', 'java.net.SocketTimeoutException', 'java.io.UncheckedIOException',
  'java.lang.ArithmeticException', 'java.lang.UnsupportedOperationException',
  'java.util.NoSuchElementException', 'java.lang.IndexOutOfBoundsException',
];

function parseArgs() {
  const a = process.argv.slice(2);
  const get = (k, d) => { const i = a.indexOf(k); return i >= 0 ? a[i + 1] : d; };
  return {
    kinds: Number(get('--kinds', 5)),
    perKind: Number(get('--per-kind', 6)),
    baseUrl: get('--base-url', 'http://localhost:8080'),
    skipNew: a.includes('--skip-new'),
    out: get('--out', null),
    runId: get('--run-id', String(Date.now())),
  };
}

// ── n8n 규칙 읽기 ─────────────────────────────────────────────
function loadRules() {
  const wf = JSON.parse(fs.readFileSync(WORKFLOW, 'utf-8'));
  const node = name => wf.nodes.find(n => n.name === name);
  const limitParam = node('Query Loki').parameters.queryParameters.parameters.find(p => p.name === 'limit');
  const buildCode = node('Build Prompt').parameters.jsCode;
  const m = buildCode.match(/const maxChars = (\d+);/);
  return { limit: Number(limitParam.value), maxChars: m ? Number(m[1]) : null, buildCode };
}

// ── 실제 로그를 틀로 K 종류 × M 건 만들기 ─────────────────────────
function loadTemplates() {
  const text = fs.readFileSync(FIXTURE, 'utf-8');
  const re = /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} /gm;
  const idx = []; let m;
  while ((m = re.exec(text))) idx.push(m.index);
  idx.push(text.length);
  const events = [];
  for (let i = 0; i < idx.length - 1; i++) events.push(text.slice(idx[i], idx[i + 1]).replace(/\n$/, ''));
  if (events.length < 1) throw new Error('fixture 에 ERROR 로그가 없습니다');
  return events;
}

function buildEvents({ kinds, perKind, runId }, templates) {
  if (kinds > EXCEPTION_CLASSES.length) throw new Error(`kinds 는 최대 ${EXCEPTION_CLASSES.length}`);
  const total = kinds * perKind;
  const events = [];               // 오래된 순 (round-robin: 종류가 번갈아 나온다)
  const base = Date.parse('2026-12-11T12:55:16.000+09:00');
  for (let m = 0; m < perKind; m++) {
    for (let k = 0; k < kinds; k++) {
      const seq = m * kinds + k;
      const tpl = templates[k % templates.length].split('\n');
      const exCls = EXCEPTION_CLASSES[k];
      const marker = `kind-${k + 1}`;
      const lines = tpl.map((line, i) => {
        if (i === 0) {   // 로그 헤더: [i/N] 과 itemId 만 바꾼다
          const ts = new Date(base + seq).toISOString().replace('T', ' ').replace('Z', '').replace(/\.(\d{3}).*/, '.$1');
          return line.replace(/^\S+ \S+/, ts).replace(/\[\d+\/\d+\]/, `[${seq + 1}/${total}]`).replace(/ITEM-\d+/, `ITEM-${1000 + seq + 1}`);
        }
        if (i === 1) return `${exCls}: ${marker} 처리 실패 - 요청 #${seq + 1}`;                       // 예외 헤더
        if (/^\s+at com\.example\.demo\.ErrorTestController\.simulateRandomError\(/.test(line)) {      // 첫 앱 프레임
          return `\tat com.example.demo.kind${k + 1}.R${runId}Handler${k + 1}.run(Handler${k + 1}.java:${100 + k + 1})`;
        }
        return line;
      });
      events.push({ kind: k + 1, marker, exCls, ts: base + seq, line: lines.join('\n') });
    }
  }
  return events;
}

// ── 기존 방식: 규칙 재현 (Build Prompt 코드를 그대로 실행) ─────────────
function runOld(events, rules) {
  const newestFirst = [...events].sort((x, y) => y.ts - x.ts).slice(0, rules.limit);   // Loki 기본(최신순) + limit
  const lokiResponse = { status: 'success', data: { resultType: 'streams', result: [{ stream: { level: 'ERROR' }, values: newestFirst.map(e => [String(e.ts * 1e6), e.line]) }] } };
  const alertInfo = { alertTitle: 'AI Error Analysis', alertStatus: 'firing', timeRange: 'n/a' };
  const $input = { first: () => ({ json: lokiResponse }) };
  const $ = () => ({ first: () => ({ json: alertInfo }) });
  const out = new Function('$input', '$', rules.buildCode)($input, $)[0].json;
  const prompt = out.userPrompt;
  const included = new Set();
  for (const e of events) {
    const header = `${e.exCls}: ${e.marker} `;      // 예외 헤더가 프롬프트에 온전히 보이면 그 종류를 포함한 것으로 센다
    if (prompt.includes(header)) included.add(e.kind);
  }
  return {
    eventsFetched: newestFirst.length,
    promptChars: prompt.length,
    truncated: prompt.endsWith('... (truncated)'),
    includedKinds: [...included].sort((a, b) => a - b),
  };
}

// ── 새 방식: 실행 중인 앱에 실제로 보내 센다 ──────────────────────────
async function prom(baseUrl, name) {
  const t = await (await fetch(`${baseUrl}/actuator/prometheus`)).text();
  const line = t.split('\n').find(l => new RegExp(`^${name}(\\{| )`).test(l));
  return line ? Number(line.trim().split(/\s+/).pop()) : 0;
}

async function runNew(events, baseUrl) {
  const before = await prom(baseUrl, 'llm_analysis_calls_total');
  const fingerprints = new Set(); let isNewCount = 0;
  for (const e of events) {   // 오래된 순으로 전송
    const lines = e.line.split('\n');
    const stackTrace = lines.slice(1).join('\n');
    const exceptionClass = lines[1].split(':')[0];
    const message = lines[1].slice(exceptionClass.length + 2);
    const res = await fetch(`${baseUrl}/api/errors`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ exceptionClass, message, stackTrace }) });
    if (!res.ok) throw new Error(`POST /api/errors → HTTP ${res.status}`);
    const body = await res.json();
    fingerprints.add(body.fingerprint);
    if (body.isNew) isNewCount++;
  }
  // 분석이 끝날 때까지 호출 카운터가 안정될 때까지 기다린다 (최대 15초)
  let last = -1, stable = 0;
  for (let i = 0; i < 15 && stable < 3; i++) {
    const cur = await prom(baseUrl, 'llm_analysis_calls_total');
    stable = cur === last ? stable + 1 : 0; last = cur;
    await new Promise(r => setTimeout(r, 1000));
  }
  return { requestedKinds: fingerprints.size, newCauses: isNewCount, llmCallsDelta: last - before };
}

(async () => {
  const args = parseArgs();
  const rules = loadRules();
  const events = buildEvents(args, loadTemplates());
  const avg = Math.round(events.reduce((s, e) => s + e.line.length, 0) / events.length);

  const result = {
    note: 'n8n 규칙을 재현해 계산한 비교입니다. 실제 n8n 을 돌린 측정이 아닙니다 (새 방식은 실행 중인 앱에 실제로 전송해 센 값).',
    rules: { source: 'aimonitor/n8n/workflows/ai-error-analyzer.json', lokiLimit: rules.limit, maxChars: rules.maxChars },
    input: { kinds: args.kinds, perKind: args.perKind, events: events.length, avgEventChars: avg },
    old: runOld(events, rules),
  };
  result.old.includedKindCount = result.old.includedKinds.length;
  if (!args.skipNew) result.new = await runNew(events, args.baseUrl);

  const text = JSON.stringify(result, null, 2);
  if (args.out) fs.writeFileSync(args.out, text);
  console.log(text);
})().catch(e => { console.error('ERROR:', e.message); process.exit(1); });
