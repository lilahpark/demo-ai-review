package com.example.demo.error.analysis;

import com.example.demo.error.AnalysisRequest;

/**
 * 실제 호출 없이 고정 형식의 결과를 돌려준다. k6 부하 테스트는 반드시 이 구현으로 (비용 0원).
 * delayMs 로 LLM 응답 지연을 흉내 낼 수 있다.
 */
public class FakeErrorAnalyzer implements ErrorAnalyzer {

    private final long delayMs;

    public FakeErrorAnalyzer(long delayMs) {
        this.delayMs = delayMs;
    }

    @Override
    public String analyze(AnalysisRequest request) {
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("분석 중 인터럽트", e);
            }
        }
        return "[FAKE] " + request.exceptionClass() + " @ " + request.location()
                + " - 실제 LLM 호출 없는 가짜 분석 결과";
    }
}
