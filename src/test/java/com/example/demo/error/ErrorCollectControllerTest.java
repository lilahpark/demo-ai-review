package com.example.demo.error;

import com.example.demo.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import com.example.demo.support.AnalysisTestSupport;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class ErrorCollectControllerTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    @Qualifier("analysisExecutor")
    ThreadPoolTaskExecutor analysisExecutor;

    private static final String BODY = """
            {"exceptionClass":"java.lang.NullPointerException",
             "message":"상품 정보가 null입니다",
             "stackTrace":"java.lang.NullPointerException: x\\n\\tat com.example.demo.Sample.run(Sample.java:26)\\n"}
            """;

    @BeforeEach
    void clean() {
        AnalysisTestSupport.reset(jdbc, analysisExecutor);
    }

    @Test
    void 첫_요청은_isNew_true_두번째는_false_건수_증가() throws Exception {
        mockMvc.perform(post("/api/errors").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isNew").value(true))
                .andExpect(jsonPath("$.occurrenceCount").value(1))
                .andExpect(jsonPath("$.fingerprint").isString());

        mockMvc.perform(post("/api/errors").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isNew").value(false))
                .andExpect(jsonPath("$.occurrenceCount").value(2));
    }

    @Test
    void exceptionClass가_비어_있으면_400() throws Exception {
        mockMvc.perform(post("/api/errors").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionClass\":\" \",\"message\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 스택이_없어도_수집된다() throws Exception {
        mockMvc.perform(post("/api/errors").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionClass\":\"java.lang.RuntimeException\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isNew").value(true));
    }
}
