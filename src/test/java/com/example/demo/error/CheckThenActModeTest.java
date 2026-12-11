package com.example.demo.error;

import com.example.demo.support.AnalysisTestSupport;
import com.example.demo.support.IntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/**
 * [임시 — 방식 A 와 함께 삭제] 방식 A(SELECT 로 판정)의 동작과, 경쟁에서 LLM 요청이 중복되는 것을 확인한다.
 * 아래 숫자(호출 2, 충돌 1)는 테스트 시나리오(2개 스레드를 SELECT 직후에 동시에 풀어 줌)의 결과이며
 * 부하 측정 결과가 아니다.
 *
 * 왜 2개인가: 패자가 2개 이상이면 InnoDB 가 UNIQUE 충돌 시 인덱스 레코드에 공유 락(S)을 먼저 잡고,
 * 이어지는 UPDATE(count+1)가 배타 락(X)을 요구해서 패자끼리 데드락이 난다
 * (스레드 8개로 돌렸을 때 3번 모두 UPDATE 에서 "Deadlock found" 로 일부 요청이 실패함).
 * 패자가 1개면 데드락 없이 결과가 고정된다. 데드락으로 인한 실패율은 k6 에서 측정한다.
 */
@IntegrationTest
@TestPropertySource(properties = {
        "collect.mode=a",
        "spring.datasource.hikari.maximum-pool-size=20"   // 스레드가 커넥션을 쥔 채 기다리므로 넉넉히
})
class CheckThenActModeTest {

    @MockitoSpyBean
    ErrorGroupRepository repository;

    @Autowired
    ErrorGroupStore store;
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
    }

    private static ErrorReport report(String message) {
        return new ErrorReport("java.lang.RuntimeException", message,
                "java.lang.RuntimeException: " + message + "\n\tat com.example.demo.Sample.run(Sample.java:28)\n");
    }

    private double calls() {
        return registry.get("llm.analysis.calls").counter().count();
    }

    private double conflicts() {
        return registry.get("error.collect.conflicts").counter().count();
    }

    @Test
    void collect_mode_a_이면_방식_A_구현이_선택된다() {
        assertThat(store).isInstanceOf(CheckThenActErrorGroupStore.class);
    }

    @Test
    void 경쟁이_없으면_A도_정상_같은_원인_10번이면_1행_건수_10_호출_1번() {
        double before = calls();

        int newCount = 0;
        for (int i = 0; i < 10; i++) {
            if (service.collect(report("m" + i)).isNew()) {
                newCount++;
            }
        }
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        assertThat(newCount).isEqualTo(1);
        assertThat(jdbc.sql("SELECT occurrence_count FROM error_group").query(Long.class).single()).isEqualTo(10L);
        assertThat(calls() - before).isEqualTo(1);
    }

    @Test
    void 동시에_조회하면_모두_새_원인으로_판정되어_LLM_요청이_중복된다() throws Exception {
        int threads = 2;
        double callsBefore = calls();
        double conflictsBefore = conflicts();

        // SELECT 가 끝난 직후 2개 스레드가 모두 모일 때까지 기다리게 한다 → 전원이 "없음"을 본 상태에서 INSERT 로 진행
        CyclicBarrier barrier = new CyclicBarrier(threads);
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            barrier.await(20, TimeUnit.SECONDS);
            return result;
        }).when(repository).exists(anyString());

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<CollectResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int n = i;
            futures.add(pool.submit(() -> service.collect(report("동시 " + n))));
        }
        int newCount = 0;
        for (Future<CollectResult> f : futures) {
            if (f.get(30, TimeUnit.SECONDS).isNew()) {
                newCount++;
            }
        }
        pool.shutdown();

        await().atMost(Duration.ofSeconds(10)).until(() ->
                "DONE".equals(jdbc.sql("SELECT analysis_status FROM error_group").query(String.class).single()));
        AnalysisTestSupport.awaitIdle(analysisExecutor);

        // 저장 결과는 정상: 1행, 건수 2
        assertThat(jdbc.sql("SELECT COUNT(*) FROM error_group").query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT occurrence_count FROM error_group").query(Long.class).single()).isEqualTo((long) threads);
        // 하지만 2개 요청 모두 "새 원인"으로 판정되어 LLM 이 2번 호출된다 (UNIQUE 충돌 1건은 잡혀서 건수만 증가)
        assertThat(newCount).isEqualTo(threads);
        assertThat(calls() - callsBefore).isEqualTo(threads);
        assertThat(conflicts() - conflictsBefore).isEqualTo(threads - 1);
    }
}
