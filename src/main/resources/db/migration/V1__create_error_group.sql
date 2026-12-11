-- 원인(fingerprint)별 에러 상태. 원인 하나당 한 행, 같은 원인이 오면 occurrence_count만 올린다.
CREATE TABLE error_group (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    fingerprint      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256(예외클래스|첫 앱 프레임)',
    exception_class  VARCHAR(255)  NOT NULL,
    location         VARCHAR(255)  NOT NULL COMMENT '우리 앱 코드의 첫 스택 위치 (클래스.메서드:줄)',
    sample_message   VARCHAR(1000) NULL     COMMENT '처음 들어온 에러의 메시지 (대표값)',
    sample_stack     TEXT          NULL     COMMENT '처음 들어온 에러의 스택 (대표값, 잘라서 저장)',
    occurrence_count BIGINT        NOT NULL DEFAULT 1,
    first_seen_at    DATETIME(3)   NOT NULL,
    last_seen_at     DATETIME(3)   NOT NULL,
    analysis_status  VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / DONE / FAILED',
    analyzed_at      DATETIME(3)   NULL,
    analysis_result  TEXT          NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_error_group_fingerprint UNIQUE (fingerprint)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
