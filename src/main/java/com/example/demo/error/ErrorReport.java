package com.example.demo.error;

/**
 * POST /api/errors 요청 본문. 스택은 printStackTrace 형태의 문자열로 받는다.
 */
public record ErrorReport(String exceptionClass, String message, String stackTrace) {
}
