package com.example.demo.error;

/**
 * 원인별 저장 + "새 원인인가" 판정. 구현은 collect.mode 로 고른다.
 * - b (기본): UpsertErrorGroupStore — UNIQUE INSERT 결과로 판정
 * - a (임시): CheckThenActErrorGroupStore — SELECT 로 판정 (동시성 비교 실험용, 실험 후 삭제)
 */
public interface ErrorGroupStore {

    /** @return 새 원인으로 판정되면 true (true 인 요청만 LLM 분석 이벤트가 발행된다) */
    boolean saveOrIncrement(String fingerprint, String exceptionClass, String location,
                            String sampleMessage, String sampleStack);
}
