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

/** slack.enabled=true + 로컬 가짜 서버로 전체 흐름(수집 → 분석 DONE → Slack)을 확인한다. 실제 Slack 호출 없음. */
@IntegrationTest
class SlackNotificationFlowTest {

    @DynamicPropertySource
    static void slack(DynamicPropertyRegistry registry) {
        registry.add("slack.enabled", () -> "true");
        registry.add("slack.webhook-url", () -> FakeSlackServer.SHARED.url());
    }

    private final FakeSlackServer slack = FakeSlackServer.SHARED;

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
        slack.reset();
    }

    private static ErrorReport report(String cls, int line) {
        return new ErrorReport(cls, "msg",
                cls + ": msg\n\tat com.example.demo.Sample.run(Sample.java:" + line + ")\n");
    }

    private double count(String result) {
        return registry.get("slack.notifications").tag("result", result).counter().count();
    }

    private String status(String fingerprint) {
        return jdbc.sql("SELECT analysis_status FROM error_group WHERE fingerprint = :fp")
                .param("fp", fingerprint).query(String.class).optional().orElse("(없음)");
    }

    @Test
    void 새_원인이_DONE이_되면_메시지가_정확히_1건_전송된다() {
        double before = count("success");

        CollectResult r = service.collect(report("java.lang.NullPointerException", 26));
        await().atMost(Duration.ofSeconds(10)).until(() -> slack.bodies().size() == 1);
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(status(r.fingerprint())).isEqualTo("DONE");
        String body = slack.bodies().get(0);
        assertThat(body).startsWith("{\"text\":\"[원인별 분석] java.lang.NullPointerException\\n");
        assertThat(body).contains("com.example.demo.Sample.run:26").contains("[FAKE]");
        assertThat(count("success") - before).isEqualTo(1);
    }

    @Test
    void 같은_원인을_여러_번_보내도_추가_전송은_없다() {
        CollectResult first = service.collect(report("java.lang.NullPointerException", 26));
        await().atMost(Duration.ofSeconds(10)).until(() -> slack.bodies().size() == 1);

        for (int i = 0; i < 10; i++) {
            service.collect(report("java.lang.NullPointerException", 26));
        }
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(slack.bodies()).hasSize(1);
        assertThat(status(first.fingerprint())).isEqualTo("DONE");
    }

    @Test
    void 서로_다른_3종이면_3건() {
        service.collect(report("java.lang.NullPointerException", 26));
        service.collect(report("java.lang.IllegalStateException", 27));
        service.collect(report("java.lang.RuntimeException", 28));

        await().atMost(Duration.ofSeconds(10)).until(() -> slack.bodies().size() == 3);
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(slack.bodies()).hasSize(3);
    }

    @Test
    void Slack이_500을_줘도_분석_결과_저장에는_영향이_없다() {
        slack.respondWith(500);
        double failureBefore = count("failure");

        CollectResult r = service.collect(report("java.lang.NullPointerException", 26));
        await().atMost(Duration.ofSeconds(10)).until(() -> count("failure") - failureBefore == 1);
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        var row = jdbc.sql("SELECT analysis_status, analysis_result FROM error_group WHERE fingerprint = :fp")
                .param("fp", r.fingerprint()).query().singleRow();
        assertThat(row.get("analysis_status")).isEqualTo("DONE");
        assertThat((String) row.get("analysis_result")).startsWith("[FAKE]");
        assertThat(slack.bodies()).as("재시도하지 않는다").hasSize(1);
    }
}
