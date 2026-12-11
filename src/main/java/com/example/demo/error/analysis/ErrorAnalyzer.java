package com.example.demo.error.analysis;

import com.example.demo.error.AnalysisRequest;

/**
 * 원인 1건의 대표값을 받아 분석 결과(텍스트)를 돌려주는 LLM 호출부.
 * 구현: FakeErrorAnalyzer (기본값, 비용 0원) / ClaudeErrorAnalyzer (analyzer.type=claude).
 */
public interface ErrorAnalyzer {

    String analyze(AnalysisRequest request);
}
