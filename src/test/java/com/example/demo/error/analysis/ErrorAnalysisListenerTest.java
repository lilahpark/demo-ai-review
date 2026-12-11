package com.example.demo.error.analysis;

import com.example.demo.error.NewErrorCauseEvent;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class ErrorAnalysisListenerTest {

    @Test
    void 큐가_가득_차_거부돼도_예외를_전파하지_않는다() {
        ErrorAnalysisService service = mock(ErrorAnalysisService.class);
        doThrow(new TaskRejectedException("queue full")).when(service).analyzeAsync(anyString());
        var listener = new ErrorAnalysisListener(service);

        assertThatCode(() -> listener.onNewCause(new NewErrorCauseEvent("fp"))).doesNotThrowAnyException();
    }
}
