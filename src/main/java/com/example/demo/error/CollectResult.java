package com.example.demo.error;

/**
 * 수집 결과. isNew=true 이면 이 요청이 해당 원인을 처음 저장한 요청이다.
 */
public record CollectResult(String fingerprint, boolean isNew, long occurrenceCount) {
}
