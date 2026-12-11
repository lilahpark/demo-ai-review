package com.example.demo.error;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class ErrorCollectService {

    private static final int MAX_CLASS = 255;
    private static final int MAX_LOCATION = 255;
    private static final int MAX_MESSAGE = 1000;

    private final ErrorGroupRepository repository;

    public CollectResult collect(ErrorReport report) {
        String exceptionClass = truncate(report.exceptionClass(), MAX_CLASS);
        ErrorFingerprint.Result fp = ErrorFingerprint.of(report.exceptionClass(), report.stackTrace());
        String location = truncate(fp.location(), MAX_LOCATION);

        boolean isNew = repository.insertOrIncrement(
                fp.hash(),
                exceptionClass,
                location,
                truncate(report.message(), MAX_MESSAGE),
                ErrorFingerprint.sampleStack(report.stackTrace()));

        if (isNew) {
            // LLM 분석 요청은 4단계에서 연결한다. 지금은 analysis_status=PENDING 으로만 남는다.
            log.info("새 원인 감지 - fingerprint={}, class={}, location={}", fp.hash(), exceptionClass, location);
        }
        return new CollectResult(fp.hash(), isNew, repository.findOccurrenceCount(fp.hash()));
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
