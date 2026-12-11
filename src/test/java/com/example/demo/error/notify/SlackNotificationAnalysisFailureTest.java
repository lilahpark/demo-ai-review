package com.example.demo.error.notify;

import com.example.demo.error.CollectResult;
import com.example.demo.error.ErrorCollectService;
import com.example.demo.error.ErrorReport;
import com.example.demo.error.analysis.ErrorAnalyzer;
import com.example.demo.support.AnalysisTestSupport;
import com.example.demo.support.FakeSlackServer;
import com.example.demo.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 분석이 FAILED 가 되면 Slack 으로 보내지 않는다 (DONE 이 된 뒤에만 보낸다). */
@IntegrationTest
class SlackNotificationAnalysisFailureTest {

    @DynamicPropertySource
    static void slack(DynamicPropertyRegistry registry) {
        registry.add("slack.enabled", () -> "true");
        registry.add("slack.webhook-url", () -> FakeSlackServer.SHARED.url());
    }

    @MockitoBean
    ErrorAnalyzer analyzer;

    @Autowired
    ErrorCollectService service;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
        FakeSlackServer.SHARED.reset();
    }

    @Test
    void 분석이_FAILED면_메시지를_보내지_않는다() {
        when(analyzer.analyze(any())).thenThrow(new RuntimeException("boom"));

        CollectResult r = service.collect(new ErrorReport("java.lang.RuntimeException", "m",
                "java.lang.RuntimeException: m\n\tat com.example.demo.Sample.run(Sample.java:1)\n"));
        await().atMost(Duration.ofSeconds(10)).until(() ->
                "FAILED".equals(jdbc.sql("SELECT analysis_status FROM error_group WHERE fingerprint = :fp")
                        .param("fp", r.fingerprint()).query(String.class).single()));
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(FakeSlackServer.SHARED.bodies()).isEmpty();
    }
}
