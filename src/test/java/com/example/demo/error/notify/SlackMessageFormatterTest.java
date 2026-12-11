package com.example.demo.error.notify;

import com.example.demo.error.AnalysisReport;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class SlackMessageFormatterTest {

    private static AnalysisReport report(String result) {
        return new AnalysisReport("java.lang.NullPointerException",
                "com.example.demo.ErrorTestController.simulateRandomError:50", 7,
                LocalDateTime.of(2026, 12, 11, 14, 50, 12), result);
    }

    @Test
    void 첫_줄은_원인별_분석으로_시작하고_모든_필드를_담는다() {
        String text = SlackMessageFormatter.format(report("*1. 에러 요약*\n• 원인 추정"));

        assertThat(text.lines().findFirst().orElseThrow()).startsWith("[원인별 분석]");
        assertThat(text)
                .contains("*예외 종류:* `java.lang.NullPointerException`")
                .contains("*발생 위치:* `com.example.demo.ErrorTestController.simulateRandomError:50`")
                .contains("*건수:* 7건 (분석 시점 누적)")
                .contains("*처음 발생:* 2026-12-11 14:50:12 (KST)")
                .contains("*분석 결과:*\n*1. 에러 요약*\n• 원인 추정");
    }

    @Test
    void 슬랙_특수문자는_이스케이프한다_init_링크와_채널_멘션을_막는다() {
        var r = new AnalysisReport("java.lang.RuntimeException", "com.example.Foo.<init>:12", 1,
                LocalDateTime.of(2026, 12, 11, 1, 2, 3), "a & b <!channel> <https://evil.example|click>");

        String text = SlackMessageFormatter.format(r);

        assertThat(text).contains("com.example.Foo.&lt;init&gt;:12");
        assertThat(text).contains("a &amp; b &lt;!channel&gt; &lt;https://evil.example|click&gt;");
        assertThat(text).doesNotContain("<!channel>").doesNotContain("<init>").doesNotContain("<https");
    }

    @Test
    void 분석_결과가_3000자를_넘으면_자르고_생략_표시() {
        String text = SlackMessageFormatter.format(report("가".repeat(3500)));

        assertThat(text).endsWith("\n… (이하 생략)");
        assertThat(text).contains("가".repeat(3000)).doesNotContain("가".repeat(3001));
    }

    @Test
    void 정확히_3000자면_자르지_않는다() {
        String text = SlackMessageFormatter.format(report("가".repeat(3000)));

        assertThat(text).doesNotContain("이하 생략");
    }

    @Test
    void 시각이나_결과가_없어도_깨지지_않는다() {
        var r = new AnalysisReport("java.lang.RuntimeException", "x.Y.z:1", 3, null, null);

        String text = SlackMessageFormatter.format(r);

        assertThat(text).startsWith("[원인별 분석]").contains("*처음 발생:* -");
    }
}
