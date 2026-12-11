package com.example.demo.support;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * 실제 Slack 을 대신하는 로컬 가짜 서버 (JDK 내장 HttpServer). 받은 요청 본문을 기록한다.
 * 주소의 토큰은 가짜 값이며, 로그에 새어 나가는지 확인하는 데 쓴다.
 */
public final class FakeSlackServer {

    public static final String SECRET_TOKEN = "SECRETTOKEN123456";
    private static final String PATH = "/services/T00000000/B00000000/" + SECRET_TOKEN;

    /** 통합 테스트(스프링 컨텍스트)들이 함께 쓰는 서버. 테스트마다 reset() 한다. */
    public static final FakeSlackServer SHARED = new FakeSlackServer();

    private final HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<Headers> headers = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile long delayMs = 0;

    public FakeSlackServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-slack");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", ex -> {
            headers.add(ex.getRequestHeaders());
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));   // 지연 전에 기록
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] out = (status == 200 ? "ok" : "error").getBytes(StandardCharsets.UTF_8);
            try {
                ex.sendResponseHeaders(status, out.length);
                ex.getResponseBody().write(out);
            } catch (IOException ignored) {
                // 클라이언트가 타임아웃으로 끊은 경우
            } finally {
                ex.close();
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + PATH;
    }

    public List<String> bodies() {
        return bodies;
    }

    /** 받은 요청의 헤더 (bodies() 와 같은 순서) */
    public List<Headers> headers() {
        return headers;
    }

    public void respondWith(int status) {
        this.status = status;
    }

    public void delay(long ms) {
        this.delayMs = ms;
    }

    public void reset() {
        bodies.clear();
        headers.clear();
        status = 200;
        delayMs = 0;
    }

    public void stop() {
        server.stop(0);
    }
}
