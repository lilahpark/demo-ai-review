package com.example.demo.error.notify;

import com.example.demo.error.AnalysisReport;
import com.example.demo.error.ErrorGroupRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * 분석이 DONE 이 된 뒤 원인별로 Slack Incoming Webhook 에 한 번 알린다. 재시도하지 않는다.
 * 전송 실패는 로그와 카운터에만 남기고 예외를 밖으로 던지지 않는다 (분석 결과 저장에 영향 없음).
 *
 * 주소 유출 방지: RestClient 예외 메시지에는 요청 URL 이 들어 있으므로 예외 메시지/toString 은 절대 로그에 남기지 않고,
 * 예외 클래스 이름과 HTTP 상태 코드만 남긴다.
 */
@Component
@EnableConfigurationProperties(SlackProperties.class)
@Slf4j
public class SlackNotifier {

    private final SlackProperties props;
    private final ErrorGroupRepository repository;
    private final Counter success;
    private final Counter failure;
    private final URI webhook;          // enabled=false 이면 null
    private final RestClient client;    // enabled=false 이면 null

    public SlackNotifier(SlackProperties props, ErrorGroupRepository repository, MeterRegistry registry) {
        this.props = props;
        this.repository = repository;
        // /actuator/prometheus 에서 slack_notifications_total{result="success|failure"}
        this.success = Counter.builder("slack.notifications").description("Slack 알림 전송 결과")
                .tag("result", "success").register(registry);
        this.failure = Counter.builder("slack.notifications").description("Slack 알림 전송 결과")
                .tag("result", "failure").register(registry);

        if (props.enabled()) {
            this.webhook = validatedUri(props.webhookUrl());
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(props.connectTimeoutMs())).build();
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofMillis(props.readTimeoutMs()));
            this.client = RestClient.builder().requestFactory(factory).build();
            log.info("Slack 알림 활성화");      // 주소는 남기지 않는다
        } else {
            this.webhook = null;
            this.client = null;
        }
    }

    /** 오류 메시지/원인 예외에 입력값(주소)이 들어가지 않도록 cause 를 연결하지 않는다. */
    private static URI validatedUri(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("slack.enabled=true 이면 환경 변수 SLACK_WEBHOOK_URL 이 필요합니다");
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (uri.getHost() == null || scheme == null || !(scheme.equals("https") || scheme.equals("http"))) {
                throw new IllegalArgumentException();
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("SLACK_WEBHOOK_URL 형식이 올바르지 않습니다 (http/https 주소여야 합니다)");
        }
    }

    /**
     * {"text": "..."} 를 바이트 배열로 만들어 Content-Length 를 명시한다.
     * (객체를 그대로 넘기면 길이를 모른 채 청크 전송으로 나가는데, Content-Length 없는 요청을 받아 주는지
     *  확인할 수 없는 서버에서 실패할 수 있어 길이를 명시한다.)
     */
    static byte[] jsonBody(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 16).append("{\"text\":\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append("\"}").toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 절대 예외를 던지지 않는다. */
    public void notifyAnalysisDone(String fingerprint) {
        if (!props.enabled()) {
            return;
        }
        try {
            Optional<AnalysisReport> report = repository.findAnalysisReport(fingerprint);
            if (report.isEmpty()) {
                failure.increment();
                log.warn("Slack 알림 대상 행이 없습니다 - fingerprint={}", fingerprint);
                return;
            }
            client.post()
                    .uri(webhook)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody(SlackMessageFormatter.format(report.get())))
                    .retrieve()
                    .toBodilessEntity();
            success.increment();
        } catch (RestClientResponseException e) {
            failure.increment();
            log.warn("Slack 알림 실패 - fingerprint={}, HTTP {}", fingerprint, e.getStatusCode().value());
        } catch (Exception e) {
            failure.increment();
            log.warn("Slack 알림 실패 - fingerprint={}, {}", fingerprint, e.getClass().getSimpleName());
        }
    }
}
