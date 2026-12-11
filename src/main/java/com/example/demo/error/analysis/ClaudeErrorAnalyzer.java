package com.example.demo.error.analysis;

import com.example.demo.error.AnalysisRequest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Anthropic Messages API 호출. 재시도는 하지 않는다 (비용/중복 호출 방지).
 */
public class ClaudeErrorAnalyzer implements ErrorAnalyzer {

    static final String SYSTEM_PROMPT = """
            당신은 Spring Boot 애플리케이션 장애 분석 전문가입니다.
            전달된 에러 1건(같은 원인으로 묶인 대표 사례)을 분석하여 아래 3가지 섹션으로 정리하세요. 각 섹션 헤더는 반드시 :mag: 이모지로 시작하세요.

            :mag: *1. 에러 요약*
            • 에러 유형: ...
            • 발생 위치: ...

            :mag: *2. 원인 분석*
            • 근본 원인 추정과 관련 코드 위치/조건

            :mag: *3. 조치 방안*
            • *즉시* — 지금 당장 할 수 있는 코드/설정 변경 (한 문장, 구체적으로)
            • *단기* — 며칠~몇 주 안에 적용할 개선 (한 문장)
            • *장기* — 구조/아키텍처 차원의 개선 (한 문장)

            출력 형식 — Slack mrkdwn 규칙:
            - 굵게는 *텍스트* (별표 1개), 헤더(#)와 가로 구분선(---) 사용 금지
            - 리스트는 • 으로 시작, 한국어로 간결하게
            """;

    private final RestClient restClient;
    private final AnalyzerProperties.Claude props;

    public ClaudeErrorAnalyzer(RestClient restClient, AnalyzerProperties.Claude props) {
        this.restClient = restClient;
        this.props = props;
    }

    @Override
    public String analyze(AnalysisRequest request) {
        Map<String, Object> body = Map.of(
                "model", props.model(),
                "max_tokens", props.maxTokens(),
                "system", SYSTEM_PROMPT,
                "messages", List.of(Map.of("role", "user", "content", userPrompt(request))));

        Map<String, Object> response = restClient.post()
                .uri(props.baseUrl() + "/v1/messages")
                .header("x-api-key", props.apiKey())
                .header("anthropic-version", "2023-06-01")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                });
        return extractText(response);
    }

    static String userPrompt(AnalysisRequest r) {
        return "[예외] " + r.exceptionClass() + "\n"
                + "[발생 위치] " + r.location() + "\n"
                + "[메시지] " + r.message() + "\n\n"
                + "--- 대표 스택 ---\n" + r.stack();
    }

    @SuppressWarnings("unchecked")
    static String extractText(Map<String, Object> response) {
        Object content = response == null ? null : response.get("content");
        if (!(content instanceof List<?> blocks)) {
            throw new IllegalStateException("Claude 응답에 content 가 없습니다");
        }
        String text = blocks.stream()
                .filter(b -> b instanceof Map<?, ?> m && "text".equals(m.get("type")))
                .map(b -> String.valueOf(((Map<String, Object>) b).get("text")))
                .collect(Collectors.joining("\n"));
        if (text.isBlank()) {
            throw new IllegalStateException("Claude 응답에 text 블록이 없습니다");
        }
        return text;
    }
}
