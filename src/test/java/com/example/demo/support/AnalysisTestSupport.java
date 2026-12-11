package com.example.demo.support;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Duration;
import java.util.concurrent.ThreadPoolExecutor;

import static org.awaitility.Awaitility.await;

public final class AnalysisTestSupport {

    private AnalysisTestSupport() {
    }

    /** 앞선 테스트가 남긴 비동기 분석이 끝날 때까지 기다린 뒤 테이블을 비운다. (카운터 변화량 검증이 섞이지 않게) */
    public static void reset(JdbcClient jdbc, ThreadPoolTaskExecutor executor) {
        awaitIdle(executor);
        jdbc.sql("DELETE FROM error_group").update();
    }

    public static void awaitIdle(ThreadPoolTaskExecutor executor) {
        ThreadPoolExecutor pool = executor.getThreadPoolExecutor();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> pool.getActiveCount() == 0 && pool.getQueue().isEmpty());
    }
}
