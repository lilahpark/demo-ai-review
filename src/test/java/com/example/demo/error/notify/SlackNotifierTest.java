package com.example.demo.error.notify;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.demo.error.AnalysisReport;
import com.example.demo.error.ErrorGroupRepository;
import com.example.demo.support.FakeSlackServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 실제 Slack 을 호출하지 않는다. 로컬 가짜 서버(JDK HttpServer)로 전송 동작을 확인한다. */
class SlackNotifierTest {

    private FakeSlackServer server;
    private ErrorGroupRepository repository;
    private MeterRegistry registry;
    private ListAppender<ILoggingEvent> logs;
    private Logger root;

    @BeforeEach
    void setUp() {
        server = new FakeSlackServer();
        repository = mock(ErrorGroupRepository.class);
        when(repository.findAnalysisReport("fp")).thenReturn(Optional.of(new AnalysisReport(
                "java.lang.RuntimeException", "com.example.Foo.<init>:12", 3,
                LocalDateTime.of(2026, 12, 11, 14, 50, 12), "분석 결과 & 조치")));
        registry = new SimpleMeterRegistry();
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(logs);
        server.stop();
    }

    private SlackNotifier notifier(String url, boolean enabled, int readTimeoutMs) {
        return new SlackNotifier(new SlackProperties(enabled, url, 1000, readTimeoutMs), repository, registry);
    }

    private double count(String result) {
        return registry.get("slack.notifications").tag("result", result).counter().count();
    }

    @Test
    void 성공하면_메시지_1건이_전송되고_성공_카운터가_오른다() {
        notifier(server.url(), true, 2000).notifyAnalysisDone("fp");

        assertThat(server.bodies()).hasSize(1);
        String body = server.bodies().get(0);
        assertThat(body).startsWith("{\"text\":\"[원인별 분석] java.lang.RuntimeException\\n");
        assertThat(body).contains("Foo.&lt;init&gt;:12").doesNotContain("<init>").contains("분석 결과 &amp; 조치");
        assertThat(count("success")).isEqualTo(1);
        assertThat(count("failure")).isZero();
    }

    @Test
    void 요청에_본문_길이를_명시한다_청크_전송을_쓰지_않는다() {
        notifier(server.url(), true, 2000).notifyAnalysisDone("fp");

        var headers = server.headers().get(0);
        String body = server.bodies().get(0);
        assertThat(headers.getFirst("Content-Length")).isEqualTo(String.valueOf(body.getBytes(StandardCharsets.UTF_8).length));
        assertThat(headers.getFirst("Transfer-Encoding")).isNull();
        assertThat(headers.getFirst("Content-Type")).startsWith("application/json");
    }

    @Test
    void jsonBody는_따옴표_역슬래시_개행_제어문자를_이스케이프하고_한글은_그대로_둔다() {
        String json = new String(SlackNotifier.jsonBody("a\"b\\c\n줄\t탭\u0001끝"), StandardCharsets.UTF_8);

        assertThat(json).isEqualTo("{\"text\":\"a\\\"b\\\\c\\n줄\\t탭\\u0001끝\"}");
    }

    @Test
    void 서버가_500이면_예외_없이_실패_카운터만_오르고_재시도하지_않는다() {
        server.respondWith(500);

        assertThatCode(() -> notifier(server.url(), true, 2000).notifyAnalysisDone("fp")).doesNotThrowAnyException();

        assertThat(server.bodies()).as("재시도하지 않는다").hasSize(1);
        assertThat(count("failure")).isEqualTo(1);
        assertThat(count("success")).isZero();
        assertThat(logs.list).anyMatch(e -> e.getFormattedMessage().contains("Slack 알림 실패") && e.getFormattedMessage().contains("HTTP 500"));
    }

    @Test
    void 응답이_느려_읽기_타임아웃이_나도_예외_없이_실패_처리하고_재시도하지_않는다() throws Exception {
        server.delay(700);

        assertThatCode(() -> notifier(server.url(), true, 200).notifyAnalysisDone("fp")).doesNotThrowAnyException();
        Thread.sleep(900);   // 숨은 재시도가 있다면 이 사이에 두 번째 요청이 도착한다

        assertThat(server.bodies()).as("재시도하지 않는다").hasSize(1);
        assertThat(count("failure")).isEqualTo(1);
    }

    @Test
    void 연결이_거부돼도_예외_없이_실패_처리() {
        String deadUrl = server.url();
        server.stop();

        assertThatCode(() -> notifier(deadUrl, true, 500).notifyAnalysisDone("fp")).doesNotThrowAnyException();

        assertThat(count("failure")).isEqualTo(1);
    }

    @Test
    void 대상_행이_없으면_전송하지_않고_실패로_센다() {
        when(repository.findAnalysisReport("missing")).thenReturn(Optional.empty());

        notifier(server.url(), true, 2000).notifyAnalysisDone("missing");

        assertThat(server.bodies()).isEmpty();
        assertThat(count("failure")).isEqualTo(1);
    }

    @Test
    void 꺼져_있으면_아무것도_보내지_않고_카운터도_오르지_않는다() {
        notifier(server.url(), false, 2000).notifyAnalysisDone("fp");

        assertThat(server.bodies()).isEmpty();
        assertThat(count("success")).isZero();
        assertThat(count("failure")).isZero();
    }

    @Test
    void 실패_상황에서도_로그에_웹훅_주소의_토큰이_남지_않는다() throws Exception {
        String url = server.url();
        assertThat(url).contains(FakeSlackServer.SECRET_TOKEN);

        server.respondWith(500);                                   // 1) HTTP 오류
        notifier(url, true, 2000).notifyAnalysisDone("fp");
        server.respondWith(200);
        server.delay(600);                                         // 2) 읽기 타임아웃
        notifier(url, true, 150).notifyAnalysisDone("fp");
        server.stop();                                             // 3) 연결 거부
        notifier(url, true, 500).notifyAnalysisDone("fp");

        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent e : logs.list) {
            assertThat(e.getFormattedMessage()).doesNotContain(FakeSlackServer.SECRET_TOKEN).doesNotContain("services/T0");
            assertThat(e.getThrowableProxy()).as("예외 객체(메시지에 URL 포함 가능)를 로그에 싣지 않는다").isNull();
        }
    }

    @Test
    void 설정_toString은_주소를_숨긴다() {
        var props = new SlackProperties(true, server.url(), 1000, 1000);

        assertThat(props.toString()).doesNotContain(FakeSlackServer.SECRET_TOKEN).doesNotContain("127.0.0.1");
    }

    @Test
    void 켜졌는데_주소가_없으면_시작이_실패한다() {
        assertThatThrownBy(() -> notifier("", true, 1000)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK_WEBHOOK_URL");
        assertThatThrownBy(() -> notifier(null, true, 1000)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 주소_형식이_틀리면_시작이_실패하고_오류에_입력값이_없다() {
        String bad = "ht!tp://bad host/" + FakeSlackServer.SECRET_TOKEN;

        assertThatThrownBy(() -> notifier(bad, true, 1000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(FakeSlackServer.SECRET_TOKEN)
                .hasNoCause();
    }

    @Test
    void 꺼져_있으면_주소가_비어_있어도_시작된다() {
        assertThatCode(() -> notifier("", false, 1000)).doesNotThrowAnyException();
    }
}
