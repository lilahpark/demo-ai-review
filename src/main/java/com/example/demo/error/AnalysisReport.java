package com.example.demo.error;

import java.time.LocalDateTime;

/**
 * Slack 알림에 담는 원인 1건의 요약 (error_group 의 한 행). 시각은 DB/JDBC 설정에 따른 KST 벽시계 시각.
 */
public record AnalysisReport(String exceptionClass, String location, long occurrenceCount,
                             LocalDateTime firstSeenAt, String analysisResult) {
}
