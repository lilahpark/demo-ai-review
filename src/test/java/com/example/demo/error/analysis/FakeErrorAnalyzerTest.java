package com.example.demo.error.analysis;

import com.example.demo.error.AnalysisRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FakeErrorAnalyzerTest {

    private final AnalysisRequest request =
            new AnalysisRequest("java.lang.NullPointerException", "com.example.demo.Foo.bar:10", "msg", "stack");

    @Test
    void 가짜_결과를_돌려준다() {
        String result = new FakeErrorAnalyzer(0).analyze(request);

        assertThat(result).startsWith("[FAKE]")
                .contains("java.lang.NullPointerException")
                .contains("com.example.demo.Foo.bar:10");
    }

    @Test
    void 지연_설정만큼_기다린다() {
        long start = System.nanoTime();
        new FakeErrorAnalyzer(150).analyze(request);

        assertThat((System.nanoTime() - start) / 1_000_000).isGreaterThanOrEqualTo(140);
    }
}
