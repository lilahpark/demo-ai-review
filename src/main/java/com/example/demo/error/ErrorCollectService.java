package com.example.demo.error;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class ErrorCollectService {

    private static final int MAX_CLASS = 255;
    private static final int MAX_LOCATION = 255;
    private static final int MAX_MESSAGE = 1000;

    private final ErrorGroupRepository repository;
    private final ErrorGroupStore store;
    private final ApplicationEventPublisher events;

    /**
     * 저장은 하나의 트랜잭션. 새 원인이면 이벤트만 발행하고, 분석은 커밋 이후
     * (@TransactionalEventListener AFTER_COMMIT) 에 시작된다. 롤백되면 분석은 시작되지 않는다.
     */
    @Transactional
    public CollectResult collect(ErrorReport report) {
        String exceptionClass = truncate(report.exceptionClass(), MAX_CLASS);
        ErrorFingerprint.Result fp = ErrorFingerprint.of(report.exceptionClass(), report.stackTrace());
        String location = truncate(fp.location(), MAX_LOCATION);

        boolean isNew = store.saveOrIncrement(
                fp.hash(),
                exceptionClass,
                location,
                truncate(report.message(), MAX_MESSAGE),
                ErrorFingerprint.sampleStack(report.stackTrace()));

        if (isNew) {
            log.info("새 원인 감지 - fingerprint={}, class={}, location={}", fp.hash(), exceptionClass, location);
            events.publishEvent(new NewErrorCauseEvent(fp.hash()));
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
