package com.example.demo.error.analysis;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AnalyzerProperties.class)
public class AnalyzerConfig {

    @Bean
    @ConditionalOnProperty(name = "analyzer.type", havingValue = "fake", matchIfMissing = true)
    ErrorAnalyzer fakeErrorAnalyzer(AnalyzerProperties props) {
        return new FakeErrorAnalyzer(props.fake().delayMs());
    }

    @Bean
    @ConditionalOnProperty(name = "analyzer.type", havingValue = "claude")
    ErrorAnalyzer claudeErrorAnalyzer(AnalyzerProperties props) {
        AnalyzerProperties.Claude claude = props.claude();
        if (claude.apiKey() == null || claude.apiKey().isBlank()) {
            throw new IllegalStateException("analyzer.type=claude 이면 환경 변수 CLAUDE_API_KEY 가 필요합니다");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(claude.timeoutSeconds()));
        return new ClaudeErrorAnalyzer(RestClient.builder().requestFactory(factory).build(), claude);
    }
}
