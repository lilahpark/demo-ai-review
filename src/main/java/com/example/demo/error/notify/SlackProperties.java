package com.example.demo.error.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Slack Incoming Webhook 설정. 주소는 환경 변수 SLACK_WEBHOOK_URL 로만 받는다 (코드·설정 파일·로그에 남기지 않는다).
 */
@ConfigurationProperties("slack")
public record SlackProperties(
        @DefaultValue("false") boolean enabled,
        String webhookUrl,
        @DefaultValue("3000") int connectTimeoutMs,
        @DefaultValue("5000") int readTimeoutMs) {

    /** 로그에 찍혀도 주소가 노출되지 않게 한다 */
    @Override
    public String toString() {
        return "SlackProperties[enabled=" + enabled + ", webhookUrl=****]";
    }
}
