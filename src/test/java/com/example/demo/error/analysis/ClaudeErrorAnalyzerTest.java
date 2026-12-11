package com.example.demo.error.analysis;

import com.example.demo.error.AnalysisRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 실제 Claude 를 호출하지 않는다 (비용 0원). 요청 형식과 응답 파싱만 검증한다. */
class ClaudeErrorAnalyzerTest {

    private static final String URL = "https://api.anthropic.test/v1/messages";

    private MockRestServiceServer server;
    private ClaudeErrorAnalyzer analyzer;
    private final AnalysisRequest request =
            new AnalysisRequest("java.lang.NullPointerException", "com.example.demo.Foo.bar:10", "상품 정보가 null", "stack-trace");

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var props = new AnalyzerProperties.Claude("test-key", "claude-haiku-5-5", 700, 30, "https://api.anthropic.test");
        analyzer = new ClaudeErrorAnalyzer(builder.build(), props);
    }

    @Test
    void 요청_형식과_응답_파싱() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-api-key", "test-key"))
                .andExpect(header("anthropic-version", "2023-06-01"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.model").value("claude-haiku-5-5"))
                .andExpect(jsonPath("$.max_tokens").value(700))
                .andExpect(jsonPath("$.system").isString())
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[0].content").value(org.hamcrest.Matchers.containsString("com.example.demo.Foo.bar:10")))
                .andRespond(withSuccess("""
                        {"content":[{"type":"text","text":":mag: *1. 에러 요약*"},{"type":"text","text":"두번째"}]}
                        """, MediaType.APPLICATION_JSON));

        String result = analyzer.analyze(request);

        assertThat(result).isEqualTo(":mag: *1. 에러 요약*\n두번째");
        server.verify();
    }

    @Test
    void 에러_응답이면_예외() {
        server.expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("{\"error\":\"rate_limit\"}").contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> analyzer.analyze(request)).isInstanceOf(RestClientResponseException.class);
    }

    @Test
    void text_블록이_없으면_예외() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"content\":[]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> analyzer.analyze(request)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 설정_toString은_키를_숨긴다() {
        var props = new AnalyzerProperties.Claude("sk-secret-value", "m", 1, 1, "u");

        assertThat(props.toString()).doesNotContain("sk-secret-value");
    }
}
