package com.example.demo.error;

import com.example.demo.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import com.example.demo.support.AnalysisTestSupport;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class ErrorCollectServiceTest {

    @Autowired
    ErrorCollectService service;
    @Autowired
    ErrorGroupStore store;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
    }

    private static ErrorReport report(String exceptionClass, String message, int line) {
        String stack = exceptionClass + ": " + message + "\n"
                + "\tat com.example.demo.Sample.run(Sample.java:" + line + ")\n"
                + "\tat org.springframework.Foo.bar(Foo.java:1)\n";
        return new ErrorReport(exceptionClass, message, stack);
    }

    private long rows() {
        return jdbc.sql("SELECT COUNT(*) FROM error_group").query(Long.class).single();
    }

    @Test
    void 기본_모드는_방식_B_UNIQUE_INSERT_구현() {
        assertThat(store).isInstanceOf(UpsertErrorGroupStore.class);
    }

    @Test
    void 같은_원인_10번이면_1행_건수_10_신규는_첫번째만() {
        int newCount = 0;
        CollectResult last = null;
        for (int i = 0; i < 10; i++) {
            last = service.collect(report("java.lang.NullPointerException", "productId: PRD-" + i, 26));
            if (last.isNew()) {
                newCount++;
            }
        }

        assertThat(newCount).isEqualTo(1);
        assertThat(last.occurrenceCount()).isEqualTo(10);
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void 서로_다른_3종은_3행() {
        service.collect(report("java.lang.NullPointerException", "a", 26));
        service.collect(report("java.lang.IllegalStateException", "b", 27));
        service.collect(report("java.lang.RuntimeException", "c", 28));

        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void 대표값은_처음_들어온_것이고_분석이_끝나면_DONE() {
        service.collect(report("java.lang.NullPointerException", "첫 메시지", 26));
        service.collect(report("java.lang.NullPointerException", "두번째 메시지", 26));

        // 분석은 커밋 뒤 비동기로 진행되어 PENDING → DONE 이 된다
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(() ->
                "DONE".equals(jdbc.sql("SELECT analysis_status FROM error_group").query(String.class).single()));

        var row = jdbc.sql("SELECT sample_message, location, occurrence_count FROM error_group")
                .query().singleRow();
        assertThat(row.get("sample_message")).isEqualTo("첫 메시지");
        assertThat(row.get("location")).isEqualTo("com.example.demo.Sample.run:26");
        assertThat(((Number) row.get("occurrence_count")).longValue()).isEqualTo(2);
    }

    @Test
    void 같은_원인_동시_20요청이면_신규는_정확히_1건_건수_20() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<CollectResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int n = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.collect(report("java.lang.RuntimeException", "동시 " + n, 28));
            }));
        }
        ready.await();
        go.countDown();

        long newCount = 0;
        for (Future<CollectResult> f : futures) {
            if (f.get().isNew()) {
                newCount++;
            }
        }
        pool.shutdown();

        assertThat(newCount).isEqualTo(1);
        assertThat(rows()).isEqualTo(1);
        long count = jdbc.sql("SELECT occurrence_count FROM error_group").query(Long.class).single();
        assertThat(count).isEqualTo(threads);
    }
}
