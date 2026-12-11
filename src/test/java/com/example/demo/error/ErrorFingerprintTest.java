package com.example.demo.error;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorFingerprintTest {

    private static final String NPE = "java.lang.NullPointerException";

    private static String stack(String message, int line) {
        return NPE + ": " + message + "\n"
                + "\tat com.example.demo.ErrorTestController.simulateRandomError(ErrorTestController.java:" + line + ")\n"
                + "\tat com.example.demo.ErrorTestController.burst(ErrorTestController.java:17)\n"
                + "\tat java.base/jdk.internal.reflect.NativeMethodAccessorImpl.invoke0(Native Method)\n"
                + "\tat org.springframework.web.servlet.DispatcherServlet.doDispatch(DispatcherServlet.java:963)\n";
    }

    @Test
    void 메시지만_다르면_같은_원인() {
        var a = ErrorFingerprint.of(NPE, stack("productId: PRD-2003", 26));
        var b = ErrorFingerprint.of(NPE, stack("productId: PRD-2006", 26));

        assertThat(a.hash()).isEqualTo(b.hash());
        assertThat(a.hash()).hasSize(64);
    }

    @Test
    void 줄이_다르면_다른_원인() {
        var a = ErrorFingerprint.of(NPE, stack("x", 26));
        var b = ErrorFingerprint.of(NPE, stack("x", 27));

        assertThat(a.hash()).isNotEqualTo(b.hash());
    }

    @Test
    void 예외_클래스가_다르면_다른_원인() {
        var a = ErrorFingerprint.of(NPE, stack("x", 26));
        var b = ErrorFingerprint.of("java.lang.IllegalStateException", stack("x", 26));

        assertThat(a.hash()).isNotEqualTo(b.hash());
    }

    @Test
    void 위치는_첫_앱_프레임() {
        assertThat(ErrorFingerprint.of(NPE, stack("x", 26)).location())
                .isEqualTo("com.example.demo.ErrorTestController.simulateRandomError:26");
    }

    @Test
    void 앱_프레임이_앞에_없어도_첫_앱_프레임을_찾는다() {
        String stack = NPE + ": x\n"
                + "\tat org.springframework.aop.Proxy.invoke(Proxy.java:10)\n"
                + "\tat com.example.demo.OrderService.place(OrderService.java:42)\n";

        assertThat(ErrorFingerprint.of(NPE, stack).location())
                .isEqualTo("com.example.demo.OrderService.place:42");
    }

    @Test
    void 앱_프레임이_없으면_첫_프레임() {
        String stack = NPE + ": x\n"
                + "\tat java.base/java.util.Objects.requireNonNull(Objects.java:233)\n"
                + "\tat org.springframework.Foo.bar(Foo.java:7)\n";

        assertThat(ErrorFingerprint.of(NPE, stack).location())
                .isEqualTo("java.util.Objects.requireNonNull:233");
    }

    @Test
    void 스택이_없으면_NO_STACK() {
        assertThat(ErrorFingerprint.of(NPE, null).location()).isEqualTo("NO_STACK");
        assertThat(ErrorFingerprint.of(NPE, "  ").location()).isEqualTo("NO_STACK");
        assertThat(ErrorFingerprint.of(NPE, null).hash())
                .isEqualTo(ErrorFingerprint.of(NPE, "").hash());
    }

    @Test
    void 줄번호가_없는_프레임도_처리() {
        String stack = NPE + "\n\tat com.example.demo.Foo.bar(Native Method)\n";

        assertThat(ErrorFingerprint.of(NPE, stack).location()).isEqualTo("com.example.demo.Foo.bar");
    }

    @Test
    void 대표_스택은_최대_20줄과_4000자() {
        StringBuilder sb = new StringBuilder(NPE + ": x\n");
        for (int i = 0; i < 100; i++) {
            sb.append("\tat org.springframework.Foo.m").append(i).append("(Foo.java:").append(i).append(")\n");
        }
        sb.append("\tat com.example.demo.Bar.baz(Bar.java:5)\n");

        String sample = ErrorFingerprint.sampleStack(sb.toString());

        assertThat(sample.lines().count()).isLessThanOrEqualTo(20);
        assertThat(sample.length()).isLessThanOrEqualTo(4000);
        // 앱 프레임이 있으면 프레임 중 앱 프레임을 우선 남긴다
        assertThat(sample).contains("com.example.demo.Bar.baz");
        assertThat(sample).doesNotContain("org.springframework.Foo.m1(");
    }
}
