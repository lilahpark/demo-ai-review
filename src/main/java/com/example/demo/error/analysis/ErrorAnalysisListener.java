package com.example.demo.error.analysis;

import com.example.demo.error.NewErrorCauseEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
@Slf4j
public class ErrorAnalysisListener {

    private final ErrorAnalysisService analysisService;

    /** 저장 트랜잭션이 커밋된 뒤에만 실행된다. 롤백되면 호출되지 않는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNewCause(NewErrorCauseEvent event) {
        try {
            analysisService.analyzeAsync(event.fingerprint());
        } catch (TaskRejectedException e) {
            // 큐가 가득 참: PENDING 으로 남긴다 (재처리는 오늘 범위 밖). 요청 처리는 막지 않는다.
            log.warn("분석 큐가 가득 차 PENDING 으로 남깁니다 - fingerprint={}", event.fingerprint());
        }
    }
}
