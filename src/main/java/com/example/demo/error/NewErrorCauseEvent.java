package com.example.demo.error;

/**
 * 새 원인이 처음 저장됐을 때 발행하는 이벤트. 저장 트랜잭션이 커밋된 뒤에만 분석이 시작된다.
 */
public record NewErrorCauseEvent(String fingerprint) {
}
