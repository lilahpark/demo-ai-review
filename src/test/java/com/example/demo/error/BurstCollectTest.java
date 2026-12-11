package com.example.demo.error;

import com.example.demo.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import com.example.demo.support.AnalysisTestSupport;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class BurstCollectTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
    }

    @Test
    void burst_15건이면_원인_3행_각_건수_5() throws Exception {
        mockMvc.perform(get("/burst").param("count", "15")).andExpect(status().isOk());

        List<Long> counts = jdbc.sql("SELECT occurrence_count FROM error_group ORDER BY location")
                .query(Long.class).list();
        assertThat(counts).containsExactly(5L, 5L, 5L);

        List<String> locations = jdbc.sql("SELECT location FROM error_group ORDER BY location")
                .query(String.class).list();
        assertThat(locations).allMatch(l -> l.startsWith("com.example.demo.ErrorTestController.simulateRandomError:"));
    }
}
