package com.example.demo.error;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 방식 B: 한 문장 INSERT ... ON DUPLICATE KEY UPDATE. 영향 행 수로 신규 여부를 판정하므로
 * 동시에 몇 개의 요청이 와도 UNIQUE 제약이 승자를 정확히 1명으로 만든다.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "collect.mode", havingValue = "b", matchIfMissing = true)
public class UpsertErrorGroupStore implements ErrorGroupStore {

    private final ErrorGroupRepository repository;

    @Override
    public boolean saveOrIncrement(String fingerprint, String exceptionClass, String location,
                                   String sampleMessage, String sampleStack) {
        return repository.insertOrIncrement(fingerprint, exceptionClass, location, sampleMessage, sampleStack);
    }
}
