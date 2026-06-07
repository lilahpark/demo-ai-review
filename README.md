# Demo AI Review System

## 1. Overview
이 프로젝트는 실시간 로그 모니터링(Loki, Prometheus)과 AI 기반 코드 리뷰 자동화를 목표로 하는 백엔드 학습용 프로젝트입니다.
주요 기능으로 PR 생성 시 n8n을 통한 자동 트리거 및 AI 에이전트 연동을 수행합니다.

## 2. Tech Stack
- **Language**: Java 21 / Kotlin
- **Framework**: Spring Boot 3.x, WebFlux
- **Database**: R2DBC (H2/MySQL)
- **Monitoring**: Prometheus, Grafana, Loki
- **Automation**: n8n (Workflow Orchestration)
- **Container**: Docker Compose

## 3. Architecture
```mermaid
graph TD
    A[GitHub Pull Request] -->|Webhook| B[n8n]
    B -->|Trigger| C[AI Agent]
    D[Spring Boot App] -->|Logs| E[Loki]
    E -->|Grafana| F[Dashboard]