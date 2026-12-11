package com.example.demo.error.analysis;

import com.example.demo.error.ErrorGroupRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ErrorAnalysisService {

    private final ErrorGroupRepository repository;
    private final ErrorAnalyzer analyzer;
    private final Counter calls;
    private final Counter failures;

    public ErrorAnalysisService(ErrorGroupRepository repository, ErrorAnalyzer analyzer,
                                AnalyzerProperties props, MeterRegistry registry) {
        this.repository = repository;
        this.analyzer = analyzer;
        // /actuator/prometheus 에서 llm_analysis_calls_total, llm_analysis_failures_total
        this.calls = Counter.builder("llm.analysis.calls")
                .description("LLM 분석기 호출 횟수").tag("analyzer", props.type()).register(registry);
        this.failures = Counter.builder("llm.analysis.failures")
                .description("LLM 분석기 호출 실패 횟수").tag("analyzer", props.type()).register(registry);
    }

    /** 커밋 이후 리스너에서만 호출된다. 결과는 DB 에 남긴다 (DONE / FAILED). */
    @Async("analysisExecutor")
    public void analyzeAsync(String fingerprint) {
        var target = repository.findForAnalysis(fingerprint);
        if (target.isEmpty()) {
            log.warn("분석 대상 행이 없습니다 - fingerprint={}", fingerprint);
            return;
        }
        calls.increment();
        try {
            String result = analyzer.analyze(target.get());
            repository.markDone(fingerprint, result);
        } catch (Exception e) {
            failures.increment();
            repository.markFailed(fingerprint);
            // ERROR 로 남기면 Grafana 알림 규칙을 건드리므로 WARN
            log.warn("분석 실패 - fingerprint={}, {}", fingerprint, e.toString());
        }
    }
}
