# Demo AI Review System

## 1. Overview
이 프로젝트는 실시간 로그 모니터링(Loki, Prometheus)과 AI 기반 코드 리뷰 자동화를 목표로 하는 백엔드 학습용 프로젝트입니다.
주요 기능으로 PR 생성 시 n8n을 통한 자동 트리거 및 AI 에이전트 연동을 수행합니다.

## 2. Tech Stack
- **Monitoring**: Prometheus, Grafana, Loki
- **Automation**: n8n (Workflow Orchestration)
- **Container**: Docker Compose
- **DB**: MySQL 8.4 (호스트 포트 3307), Flyway

### 로컬 실행
`aimonitor/.env.example`을 `aimonitor/.env`로 복사해 비밀번호를 채운 뒤:
`(cd aimonitor && docker compose up -d)` → `set -a; source aimonitor/.env; set +a; ./gradlew bootRun` (프로젝트 루트에서 실행)

## 3. Architecture
```mermaid
graph TD
    A[GitHub Pull Request] -->|Webhook| B[n8n]
    B -->|Trigger| C[AI Agent]
    D[Spring Boot App] -->|Logs| E[Loki]
    E -->|Grafana| F[Dashboard]
    E -->|Error 패턴 감지| G[Grafana Alert]
    G -->|Webhook| B
    B -->|에러 로그 전달| H[Claude 분석]
    H -->|원인/조치 요약| I[Slack]
```

### 장애 분석 자동화 흐름
1. Spring Boot 앱에서 발생한 에러 로그가 Loki에 수집됩니다.
2. Grafana Alert 규칙이 에러 급증을 감지하면 n8n Webhook을 호출합니다.
3. n8n이 관련 로그를 Claude에 전달해 원인을 분석합니다.
4. 분석 결과를 Slack으로 전송합니다.

> 참고: Grafana 알림 규칙의 `noDataState`를 `NoData` → `OK`로 변경했습니다. 에러가 없을 때 NoData 상태가 알림으로 처리돼 n8n이 주기적으로 실행되고, 에러 발생 순간 리포트가 2번 발송되는 문제가 있었기 때문입니다.

### 원인별 에러 수집 API (개발 중)
에러를 원인(fingerprint)별로 묶어 MySQL `error_group` 테이블에 저장합니다. 원본 로그는 Loki에 그대로 보냅니다.

`POST /api/errors` — 요청: `{ "exceptionClass": "...", "message": "...", "stackTrace": "..." }` (`exceptionClass` 필수)
→ 응답: `{ "fingerprint": "...", "isNew": true|false, "occurrenceCount": 1 }`

- fingerprint = SHA-256(예외 클래스 + 우리 앱 코드(`com.example`)의 첫 스택 위치). 메시지는 포함하지 않습니다.
- 같은 원인이면 건수만 올리고, 새 원인(`isNew=true`)일 때만 LLM 분석을 요청합니다.
- 새 원인이 저장 트랜잭션에 **커밋된 뒤에만** 비동기 분석이 시작되고(`@TransactionalEventListener(AFTER_COMMIT)`), 롤백되면 분석하지 않습니다. 결과는 `analysis_status`(PENDING/DONE/FAILED)와 `analysis_result`에 남습니다.
- 분석기 선택: `ANALYZER_TYPE=fake`(기본, 실제 호출 없음) 또는 `claude`(환경 변수 `CLAUDE_API_KEY` 필요). LLM 호출 횟수는 `/actuator/prometheus`의 `llm_analysis_calls_total`로 확인합니다.
- 동시성 비교 실험(임시): `COLLECT_MODE=b`(기본)는 UNIQUE INSERT 결과로 새 원인을 판정하고, `a`는 SELECT로 판정한 뒤 INSERT하며 UNIQUE 충돌은 잡아서 건수만 올립니다. 방식 A는 "확인 후 저장"을 순진하게 구현한 경우이며, 이 구현에서의 측정 결과만을 뜻합니다. 측정은 k6로 하고 결과는 아래에 기록할 예정이며, 기록 후 A는 삭제합니다.
- 한계: 스택 위치에 줄 번호가 들어가므로 코드 수정으로 줄이 바뀌면 같은 원인도 새 원인으로 잡힙니다.
- 테스트는 Testcontainers(MySQL 8.4)를 쓰므로 Docker가 필요하고, 로깅은 콘솔만 사용합니다(테스트가 개발 Loki로 로그를 보내 실제 알림이 발동하는 것을 막기 위함).

test 테스트 코드