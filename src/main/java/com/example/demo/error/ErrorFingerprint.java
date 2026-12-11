package com.example.demo.error;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 원인(fingerprint) 계산. fingerprint = SHA-256(예외 클래스 + "|" + 첫 앱 프레임 위치).
 * 메시지는 포함하지 않는다 (productId 같은 가변값이 달라도 같은 원인).
 * 줄 번호가 포함되므로 코드 수정으로 줄이 바뀌면 같은 원인도 새 원인으로 잡힌다.
 */
public final class ErrorFingerprint {

    static final String APP_PACKAGE = "com.example.";
    static final String NO_STACK = "NO_STACK";
    static final int MAX_SAMPLE_LINES = 20;
    static final int MAX_SAMPLE_CHARS = 4000;

    // "at java.base/java.lang.Thread.run(Thread.java:840)" → 클래스, 메서드, (파일:줄)
    private static final Pattern FRAME =
            Pattern.compile("^\\s*at\\s+(?:[\\w.]+/)?([\\w.$]+)\\.([\\w$<>]+)\\(([^)]*)\\)");

    private ErrorFingerprint() {
    }

    public record Result(String hash, String location) {
    }

    public static Result of(String exceptionClass, String stackTrace) {
        String location = location(stackTrace);
        return new Result(sha256(exceptionClass + "|" + location), location);
    }

    /** 첫 앱 프레임 → 없으면 첫 프레임 → 없으면 NO_STACK */
    static String location(String stackTrace) {
        String first = null;
        for (String line : lines(stackTrace)) {
            Matcher m = FRAME.matcher(line);
            if (!m.find()) {
                continue;
            }
            String loc = format(m);
            if (m.group(1).startsWith(APP_PACKAGE)) {
                return loc;
            }
            if (first == null) {
                first = loc;
            }
        }
        return first != null ? first : NO_STACK;
    }

    /** 대표 스택: 예외 헤더 + 앱 프레임을 우선해 최대 20줄 / 4000자. 앱 프레임이 없으면 앞 20줄. */
    static String sampleStack(String stackTrace) {
        List<String> all = lines(stackTrace);
        boolean hasApp = all.stream().anyMatch(l -> isAppFrame(l));
        List<String> picked = new ArrayList<>();
        for (String line : all) {
            boolean isFrame = FRAME.matcher(line).find();
            if (!hasApp || !isFrame || isAppFrame(line)) {
                picked.add(line);
            }
            if (picked.size() >= MAX_SAMPLE_LINES) {
                break;
            }
        }
        String joined = String.join("\n", picked);
        return joined.length() > MAX_SAMPLE_CHARS ? joined.substring(0, MAX_SAMPLE_CHARS) : joined;
    }

    private static boolean isAppFrame(String line) {
        Matcher m = FRAME.matcher(line);
        return m.find() && m.group(1).startsWith(APP_PACKAGE);
    }

    private static String format(Matcher m) {
        String base = m.group(1) + "." + m.group(2);
        String src = m.group(3);                       // 예: ErrorTestController.java:26
        int colon = src.lastIndexOf(':');
        if (colon >= 0 && colon < src.length() - 1) {
            String lineNo = src.substring(colon + 1);
            if (lineNo.chars().allMatch(Character::isDigit)) {
                return base + ":" + lineNo;
            }
        }
        return base;
    }

    private static List<String> lines(String stackTrace) {
        if (stackTrace == null || stackTrace.isBlank()) {
            return List.of();
        }
        return stackTrace.lines().toList();
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
