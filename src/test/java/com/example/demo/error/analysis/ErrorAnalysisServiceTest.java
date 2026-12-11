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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class ErrorAnalysisServiceTest {

    @Autowired
    ErrorCollectService collectService;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    MeterRegistry registry;
    @Autowired
    MockMvc mockMvc;
    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
    }

    private static ErrorReport report(String exceptionClass, int line) {
        String stack = exceptionClass + ": msg\n"
                + "\tat com.example.demo.Sample.run(Sample.java:" + line + ")\n";
        return new ErrorReport(exceptionClass, "msg", stack);
    }

    private double calls() {
        return registry.get("llm.analysis.calls").counter().count();
    }

    private double failures() {
        return registry.get("llm.analysis.failures").counter().count();
    }

    private String analysisStatus(String fingerprint) {
        return jdbc.sql("SELECT analysis_status FROM error_group WHERE fingerprint = :fp")
                .param("fp", fingerprint).query(String.class).optional().orElse("(없음)");
    }

    private void awaitDone(String fingerprint) {
        await().atMost(Duration.ofSeconds(10)).until(() -> "DONE".equals(analysisStatus(fingerprint)));
    }

    @Test
    void 새_원인이면_분석되어_DONE과_결과가_저장되고_카운터가_1_오른다() {
        double before = calls();

        CollectResult r = collectService.collect(report("java.lang.NullPointerException", 26));
        awaitDone(r.fingerprint());

        var row = jdbc.sql("SELECT analysis_status, analysis_result, analyzed_at FROM error_group").query().singleRow();
        assertThat(row.get("analysis_status")).isEqualTo("DONE");
        assertThat((String) row.get("analysis_result")).startsWith("[FAKE]");
        assertThat(row.get("analyzed_at")).isNotNull();
        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 같은_원인을_10번_더_보내도_LLM_호출은_늘지_않는다() {
        double before = calls();
        CollectResult first = collectService.collect(report("java.lang.NullPointerException", 26));
        awaitDone(first.fingerprint());

        for (int i = 0; i < 10; i++) {
            collectService.collect(report("java.lang.NullPointerException", 26));
        }
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 서로_다른_3종이면_호출_3번() {
        double before = calls();

        collectService.collect(report("java.lang.NullPointerException", 26));
        collectService.collect(report("java.lang.IllegalStateException", 27));
        collectService.collect(report("java.lang.RuntimeException", 28));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.sql("SELECT COUNT(*) FROM error_group WHERE analysis_status = 'DONE'")
                        .query(Long.class).single()).isEqualTo(3L));

        assertThat(calls() - before).isEqualTo(3);
    }

    @Test
    void 같은_새_원인을_동시_20요청으로_보내도_LLM_호출은_정확히_1번() throws Exception {
        double before = calls();
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<CollectResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return collectService.collect(report("java.lang.RuntimeException", 28));
            }));
        }
        ready.await();
        go.countDown();
        String fingerprint = null;
        for (Future<CollectResult> f : futures) {
            fingerprint = f.get().fingerprint();
        }
        pool.shutdown();

        awaitDone(fingerprint);
        AnalysisTestSupport.awaitIdle(analysisExecutor);
        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 커밋_전에는_분석이_시작되지_않고_커밋_후에_시작된다() {
        var tx = new TransactionTemplate(txManager);
        double before = calls();
        String[] fp = new String[1];

        tx.executeWithoutResult(s -> {
            CollectResult r = collectService.collect(report("java.lang.NullPointerException", 26));
            fp[0] = r.fingerprint();
            assertThat(r.isNew()).isTrue();
            sleep(400);   // 트랜잭션을 연 채로 충분히 기다린다
            assertThat(calls() - before).as("커밋 전에는 분석기가 호출되면 안 된다").isZero();
        });

        awaitDone(fp[0]);   // 커밋 이후에는 분석이 시작돼 DONE 이 된다
        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 롤백되면_분석이_시작되지_않는다() {
        var tx = new TransactionTemplate(txManager);
        double before = calls();

        tx.executeWithoutResult(s -> {
            CollectResult r = collectService.collect(report("java.lang.NullPointerException", 26));
            assertThat(r.isNew()).isTrue();
            s.setRollbackOnly();
        });
        sleep(600);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM error_group").query(Long.class).single()).isZero();
        assertThat(calls() - before).as("롤백된 원인은 분석하지 않는다").isZero();

        // 롤백 뒤에도 정상 흐름은 살아 있다
        CollectResult ok = collectService.collect(report("java.lang.IllegalStateException", 27));
        awaitDone(ok.fingerprint());
        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 호출_횟수는_prometheus_엔드포인트로_노출된다() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("llm_analysis_calls_total")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("llm_analysis_failures_total")));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
