package com.example.demo.error;

/**
 * LLM 분석에 보내는 원인 1건의 대표값 (error_group 의 sample_* 컬럼).
 */
public record AnalysisRequest(String exceptionClass, String location, String message, String stack) {
}
