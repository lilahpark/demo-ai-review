package com.example.demo.error.analysis;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("analyzer")
public record AnalyzerProperties(
        @DefaultValue("fake") String type,          // fake | claude
        @DefaultValue Fake fake,
        @DefaultValue Claude claude) {

    public record Fake(@DefaultValue("0") long delayMs) {
    }

    public record Claude(
            String apiKey,                                   // 환경 변수 CLAUDE_API_KEY
            @DefaultValue("claude-haiku-5-5") String model,
            @DefaultValue("700") int maxTokens,
            @DefaultValue("30") int timeoutSeconds,
            @DefaultValue("https://api.anthropic.com") String baseUrl) {

        /** 로그에 찍혀도 키가 노출되지 않게 한다 */
        @Override
        public String toString() {
            return "Claude[model=" + model + ", maxTokens=" + maxTokens + ", apiKey=****]";
        }
    }
}
