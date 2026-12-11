package com.example.demo.error.analysis;

import com.example.demo.error.CollectResult;
import com.example.demo.error.ErrorCollectService;
import com.example.demo.error.ErrorReport;
import com.example.demo.support.AnalysisTestSupport;
import com.example.demo.support.IntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@IntegrationTest
class ErrorAnalysisFailureTest {

    @MockitoBean
    ErrorAnalyzer analyzer;

    @Autowired
    ErrorCollectService collectService;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    MeterRegistry registry;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
    }

    @Test
    void 분석기가_예외를_던지면_FAILED_결과는_비고_실패_카운터가_오른다() {
        when(analyzer.analyze(any())).thenThrow(new RuntimeException("boom"));
        double callsBefore = registry.get("llm.analysis.calls").counter().count();
        double failuresBefore = registry.get("llm.analysis.failures").counter().count();

        CollectResult r = collectService.collect(new ErrorReport("java.lang.RuntimeException", "x",
                "java.lang.RuntimeException: x\n\tat com.example.demo.Sample.run(Sample.java:1)\n"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.sql("SELECT analysis_status FROM error_group WHERE fingerprint = :fp")
                        .param("fp", r.fingerprint()).query(String.class).single()).isEqualTo("FAILED"));
        var row = jdbc.sql("SELECT analysis_result, analyzed_at FROM error_group").query().singleRow();
        assertThat(row.get("analysis_result")).isNull();
        assertThat(row.get("analyzed_at")).isNotNull();
        assertThat(registry.get("llm.analysis.calls").counter().count() - callsBefore).isEqualTo(1);
        assertThat(registry.get("llm.analysis.failures").counter().count() - failuresBefore).isEqualTo(1);
    }
}
