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

test 테스트 코드