package com.example.demo.error.notify;

import com.example.demo.error.AnalysisReport;

import java.time.format.DateTimeFormatter;

/**
 * 원인별 분석 결과를 Slack mrkdwn 메시지로 만든다. 첫 줄은 항상 "[원인별 분석]" 으로 시작한다.
 */
public final class SlackMessageFormatter {

    static final String TITLE = "[원인별 분석]";
    static final int MAX_RESULT_CHARS = 3000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private SlackMessageFormatter() {
    }

    public static String format(AnalysisReport r) {
        String result = r.analysisResult() == null ? "" : r.analysisResult();
        boolean truncated = result.length() > MAX_RESULT_CHARS;
        if (truncated) {
            result = result.substring(0, MAX_RESULT_CHARS);
        }
        String firstSeen = r.firstSeenAt() == null ? "-" : r.firstSeenAt().format(TIME) + " (KST)";

        StringBuilder sb = new StringBuilder();
        sb.append(TITLE).append(' ').append(escape(r.exceptionClass())).append('\n');
        sb.append("*예외 종류:* `").append(escape(r.exceptionClass())).append("`\n");
        sb.append("*발생 위치:* `").append(escape(r.location())).append("`\n");
        sb.append("*건수:* ").append(r.occurrenceCount()).append("건 (분석 시점 누적)\n");
        sb.append("*처음 발생:* ").append(firstSeen).append('\n');
        sb.append("*분석 결과:*\n").append(escape(result));
        if (truncated) {
            sb.append("\n… (이하 생략)");
        }
        return sb.toString();
    }

    /**
     * Slack 은 &, <, > 를 특수 문자로 취급한다. 이스케이프하지 않으면 `Foo.<init>` 이 링크로 오해되고,
     * LLM 출력의 <!channel> 같은 문자열이 전체 멘션을 일으킬 수 있다.
     */
    static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
