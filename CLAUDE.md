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
- Slack 전송은 분석 워커 스레드에서 실행된다(원인당 1회, 장애 시 워커 하나를 최대 약 8초 점유). 별도 풀은 두지 않았고, 규모가 커지면 전송 전용 스레드풀로 분리한다.

# 후속 단계 메모 (결정됨)
- 방식 A = "SELECT로 새 원인 판정, INSERT의 UNIQUE 충돌은 잡아서 count+1" (흔한 순진한 구현). A가 항상 중복 호출을 낸다는 주장이 아니라 이 구현에서 측정한 결과로만 서술한다.
- A는 7단계에서 삭제 완료. 측정에 쓴 코드는 커밋 `b1cbb1a`(A 도입은 `906de12`)이며 README 측정 결과 옆에 남겼다. A를 다시 측정하려면 이 커밋을 체크아웃한다.
- 경쟁 재현 테스트의 숫자(호출 2, 충돌 1)는 테스트용이다. README 측정 결과에 섞지 않는다.
- 방식 A는 패자가 2개 이상이면 InnoDB 데드락(UNIQUE 충돌 시 S락 → UPDATE의 X락 업그레이드)으로 일부 요청이 실패한다(스레드 8개 테스트에서 3/3회 확인). k6의 실패율로 측정해 기록한다.
- 6단계 k6 설계: 새 원인 수를 분석 큐 크기(100)보다 충분히 적게 잡아, 큐 거부(PENDING)가 결과를 흐리지 않게 한다.
- 중복 호출 수 = llm_analysis_calls_total − 분석이 시도된 원인 수(PENDING이 아닌 행).
- 7단계 시작 때 본 측정을 한다: `loadtest/run.sh` (방식당 3회, b/a 번갈아). `valid: false` 인 실행은 표에서 제외하고 사유를 적는다.
- 7단계에 기존 방식과의 "원인 누락" 비교를 넣는다: `loadtest/compare_truncation.js`. 결과에는 반드시 "n8n 규칙을 재현해 계산한 비교, 실제 n8n 측정 아님"이라고 쓴다.
- 스모크 실행(`DURATION_S=10` 등)과 도구 검증 중 나온 숫자는 README에 쓰지 않는다.
- 원인 수 상한 = 5 + floor(DURATION/WAVE) + 1 (웨이브가 하나 더 생길 수 있음). 첫 측정은 이 상한을 25로 잘못 잡아 A 2회가 무효로 표시됐고, 상한을 고쳐 b/a를 다시 측정했다 (경위는 README에 기록).
- 8단계(Slack): 웹훅 주소는 환경 변수 SLACK_WEBHOOK_URL로만 받고 코드·설정·로그에 남기지 않는다. 예외 메시지에는 요청 URL이 들어 있으니 로그에는 예외 클래스와 HTTP 상태만 남긴다. run.sh(k6 측정)는 항상 slack.enabled=false로 강제한다.
