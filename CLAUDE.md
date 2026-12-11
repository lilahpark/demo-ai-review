# 프로젝트 맥락
- 개인 포트폴리오용 프로젝트. 백엔드 3년 차 개발자의 이력서에 들어간다. 비용은 최소로(Claude API 선불 5달러뿐).
- 현재 구조: Spring 앱 에러 → loki4j로 Loki → Grafana 알림(최근 5분 ERROR > 5) → n8n이 Loki에서 로그 조회 → 6,000자로 잘라 Claude에 분석 요청 → Slack.
- 문제: 로그를 시간순으로 잘라 보내서 에러 3종 중 1종이 분석에서 빠진다(15건, 30건에서 2번 재현).

# 오늘 목표
Spring에 "원인별 묶기 수집 API"를 만들어 원인마다 한 번만 LLM 분석을 요청하고, k6로 부하를 걸어 before/after를 측정한다.

# 결정된 사항 (바꾸지 말 것)
- 앱에서 에러가 나면 수집 API(POST /api/errors)가 받아 MySQL에 원인(fingerprint)별로 저장한다.
  - fingerprint = 예외 클래스 + 우리 앱 코드의 첫 스택 위치(클래스.메서드:줄)
  - 원인 하나당 한 행만 저장하고, 같은 원인이 오면 건수만 올린다. 개별 로그는 DB에 저장하지 않는다.
  - fingerprint에 UNIQUE 제약. 새 원인이 처음 INSERT될 때만 LLM 분석을 비동기로 요청하고, 분석 여부를 DB에 남긴다.
- 원본 로그는 지금처럼 Loki에도 보낸다. Loki = 원본 로그 검색용, MySQL = 원인별 상태 관리용.
- MySQL 8은 aimonitor/docker-compose.yml에 추가. 로컬에 이미 MySQL이 3306을 쓰므로 호스트 포트는 3307.
- 비밀번호는 aimonitor/.env로 분리하고 .gitignore에 추가. 값 없는 .env.example만 커밋. application.yaml에는 환경 변수(DB_PASSWORD)로.
- 스키마는 Flyway 마이그레이션 파일로 관리.
- LLM 호출부는 ErrorAnalyzer 인터페이스로 분리. 가짜 구현(FakeErrorAnalyzer, 기본값)과 Claude 구현. k6 부하 테스트는 반드시 가짜 구현으로(비용 0원).
- Claude API 키는 환경 변수 CLAUDE_API_KEY로 받는다. ANTHROPIC_API_KEY라는 이름은 쓰지 마라(Claude Code가 그 변수를 읽으면 구독 대신 API 요금으로 동작한다).
- LLM 호출 횟수는 Micrometer 카운터로 /actuator/prometheus에 노출.
- 동시성 비교 실험: 방식 A(조회 후 없으면 저장하고 LLM 호출) vs 방식 B(UNIQUE로 INSERT 먼저 시도, 성공한 요청만 LLM 호출). 설정값으로 전환, 실험이 끝나면 A는 삭제.
- k6 스크립트는 loadtest/ 폴더. 동시 사용자 50명, 1분, 에러 5종을 섞고 처음 보는 원인도 섞는다. p95, 실패율, 요청 수 측정.

# 진행 순서
1. MySQL 추가(docker-compose, .env, Flyway 연결)
2. 테이블 설계 설명(코드 전)
3. 수집 API + /burst 에러 연결 + 테스트 코드
4. LLM 인터페이스 분리 + 호출 카운터
5. 동시성 비교 실험 준비
6. k6 스크립트
7. 측정 결과를 표로 정리

# 작업 규칙
- 단계마다 계획을 먼저 보여 주고 내가 승인한 뒤 코드를 쓴다.
- 커밋은 내가 확인한 뒤에. 브랜치는 feat/error-grouping.
- 측정하지 않은 수치는 문서나 README에 쓰지 않는다.

# 알려진 한계
- 분석 큐(스레드풀 4개, 큐 100)가 가득 차 거부된 원인은 `analysis_status = PENDING`으로 남고, 현재는 재처리하지 않는다.
