package com.example.demo.error.notify;

import com.example.demo.error.CollectResult;
import com.example.demo.error.ErrorCollectService;
import com.example.demo.error.ErrorReport;
import com.example.demo.support.AnalysisTestSupport;
import com.example.demo.support.FakeSlackServer;
import com.example.demo.support.IntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** slack.enabled=false(기본값)이면, 주소가 설정돼 있어도 아무것도 보내지 않는다. */
@IntegrationTest
class SlackNotificationNotSentTest {

    @DynamicPropertySource
    static void slack(DynamicPropertyRegistry registry) {
        registry.add("slack.enabled", () -> "false");
        registry.add("slack.webhook-url", () -> FakeSlackServer.SHARED.url());
    }

    @Autowired
    ErrorCollectService service;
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
        FakeSlackServer.SHARED.reset();
    }

    @Test
    void 꺼져_있으면_DONE이_돼도_요청이_0건이고_카운터도_오르지_않는다() {
        CollectResult r = service.collect(new ErrorReport("java.lang.RuntimeException", "m",
                "java.lang.RuntimeException: m\n\tat com.example.demo.Sample.run(Sample.java:1)\n"));
        await().atMost(Duration.ofSeconds(10)).until(() ->
                "DONE".equals(jdbc.sql("SELECT analysis_status FROM error_group WHERE fingerprint = :fp")
                        .param("fp", r.fingerprint()).query(String.class).single()));
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(FakeSlackServer.SHARED.bodies()).isEmpty();
        assertThat(registry.get("slack.notifications").tag("result", "success").counter().count()).isZero();
        assertThat(registry.get("slack.notifications").tag("result", "failure").counter().count()).isZero();
    }
}
