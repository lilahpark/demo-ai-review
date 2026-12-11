package com.example.demo.error;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ErrorGroupRepository {

    private final JdbcClient jdbc;

    /**
     * 방식 B: 한 문장으로 INSERT 하고, fingerprint 가 이미 있으면 건수만 올린다 (UNIQUE 제약에 의존).
     * MySQL 영향 행 수: 새 행 = 1, 기존 행 갱신 = 2.
     *
     * @return 새 원인이면 true
     */
    public boolean insertOrIncrement(String fingerprint, String exceptionClass, String location,
                                     String sampleMessage, String sampleStack) {
        int rows = jdbc.sql("""
                        INSERT INTO error_group
                            (fingerprint, exception_class, location, sample_message, sample_stack,
                             occurrence_count, first_seen_at, last_seen_at, analysis_status)
                        VALUES
                            (:fingerprint, :exceptionClass, :location, :sampleMessage, :sampleStack,
                             1, NOW(3), NOW(3), 'PENDING')
                        ON DUPLICATE KEY UPDATE
                            occurrence_count = occurrence_count + 1,
                            last_seen_at = NOW(3)
                        """)
                .param("fingerprint", fingerprint)
                .param("exceptionClass", exceptionClass)
                .param("location", location)
                .param("sampleMessage", sampleMessage)
                .param("sampleStack", sampleStack)
                .update();
        return rows == 1;
    }

    public long findOccurrenceCount(String fingerprint) {
        return jdbc.sql("SELECT occurrence_count FROM error_group WHERE fingerprint = :fingerprint")
                .param("fingerprint", fingerprint)
                .query(Long.class)
                .single();
    }

    /** 분석에 보낼 대표값 조회 */
    public Optional<AnalysisRequest> findForAnalysis(String fingerprint) {
        return jdbc.sql("""
                        SELECT exception_class, location, sample_message, sample_stack
                        FROM error_group WHERE fingerprint = :fingerprint
                        """)
                .param("fingerprint", fingerprint)
                .query((rs, n) -> new AnalysisRequest(
                        rs.getString("exception_class"),
                        rs.getString("location"),
                        rs.getString("sample_message"),
                        rs.getString("sample_stack")))
                .optional();
    }

    /** PENDING 인 행만 DONE 으로 바꾼다 (한 번만 반영) */
    public boolean markDone(String fingerprint, String result) {
        return jdbc.sql("""
                        UPDATE error_group
                        SET analysis_status = 'DONE', analysis_result = :result, analyzed_at = NOW(3)
                        WHERE fingerprint = :fingerprint AND analysis_status = 'PENDING'
                        """)
                .param("result", result)
                .param("fingerprint", fingerprint)
                .update() == 1;
    }

    /** PENDING 인 행만 FAILED 로 바꾼다 */
    public boolean markFailed(String fingerprint) {
        return jdbc.sql("""
                        UPDATE error_group
                        SET analysis_status = 'FAILED', analyzed_at = NOW(3)
                        WHERE fingerprint = :fingerprint AND analysis_status = 'PENDING'
                        """)
                .param("fingerprint", fingerprint)
                .update() == 1;
    }

    /** Slack 알림용 요약 조회 (분석 결과 포함) */
    public Optional<AnalysisReport> findAnalysisReport(String fingerprint) {
        return jdbc.sql("""
                        SELECT exception_class, location, occurrence_count, first_seen_at, analysis_result
                        FROM error_group WHERE fingerprint = :fingerprint
                        """)
                .param("fingerprint", fingerprint)
                .query((rs, n) -> new AnalysisReport(
                        rs.getString("exception_class"),
                        rs.getString("location"),
                        rs.getLong("occurrence_count"),
                        rs.getObject("first_seen_at", java.time.LocalDateTime.class),
                        rs.getString("analysis_result")))
                .optional();
    }
}
