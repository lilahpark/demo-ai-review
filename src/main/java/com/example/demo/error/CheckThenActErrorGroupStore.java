package com.example.demo.error;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * [임시 — 동시성 비교 실험용. 7단계에서 결과를 기록한 뒤 이 클래스와 저장소의 A 전용 메서드를 삭제한다]
 *
 * 방식 A: "조회 후 없으면 저장" 을 순진하게 구현한 경우.
 * 새 원인 여부를 SELECT 결과로 판정한다. 동시에 온 요청들이 모두 "없음"을 보면 모두 새 원인으로 판정되어
 * LLM 분석 요청이 중복된다. INSERT 가 UNIQUE 충돌로 실패하면 (500 을 막으려고) 예외를 잡아 건수만 올린다.
 */
@Component
@ConditionalOnProperty(name = "collect.mode", havingValue = "a")
public class CheckThenActErrorGroupStore implements ErrorGroupStore {

    private final ErrorGroupRepository repository;
    private final Counter conflicts;

    public CheckThenActErrorGroupStore(ErrorGroupRepository repository, MeterRegistry registry) {
        this.repository = repository;
        // /actuator/prometheus 의 error_collect_conflicts_total
        this.conflicts = Counter.builder("error.collect.conflicts")
                .description("방식 A: INSERT 가 UNIQUE 충돌로 실패한 횟수 (경쟁이 있었다는 뜻)")
                .tag("mode", "a").register(registry);
    }

    @Override
    public boolean saveOrIncrement(String fingerprint, String exceptionClass, String location,
                                   String sampleMessage, String sampleStack) {
        if (repository.exists(fingerprint)) {                       // 1) 조회
            repository.incrementCount(fingerprint);
            return false;
        }
        try {                                                        // 2) 없으면 저장
            repository.insert(fingerprint, exceptionClass, location, sampleMessage, sampleStack);
        } catch (DuplicateKeyException e) {
            conflicts.increment();                                   // 그 사이 다른 요청이 먼저 저장함
            repository.incrementCount(fingerprint);
        }
        return true;                                                 // 3) 판정은 1) 의 조회 결과 기준
    }
}
