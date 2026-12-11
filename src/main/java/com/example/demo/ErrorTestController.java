package com.example.demo;

import com.example.demo.error.ErrorCollectService;
import com.example.demo.error.ErrorReport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.PrintWriter;
import java.io.StringWriter;

@RestController
@Slf4j
@RequiredArgsConstructor
public class ErrorTestController {

    private final ErrorCollectService errorCollectService;

    @GetMapping("/burst")
    public void burst(
            @RequestParam(defaultValue = "15") int count
    ) {
        for (int i = 1; i <= count; i++) {
            try {
                simulateRandomError(i);
            } catch (Exception e) {
                // 원본 로그는 지금처럼 Loki 로 보낸다 (원본 로그 검색용)
                log.error("[{}/{}] 배치 처리 중 에러 발생 - itemId: ITEM-{}", i, count, 1000 + i, e);
                // 원인별 상태 관리는 MySQL (수집 API 와 같은 서비스)
                collectSafely(e);
            }
        }
    }

    /** DB 장애가 앱의 에러 처리를 깨지 않도록 막는다. ERROR 로 남기면 알림 규칙을 건드리므로 WARN 만 남긴다. */
    private void collectSafely(Exception e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            errorCollectService.collect(new ErrorReport(e.getClass().getName(), e.getMessage(), sw.toString()));
        } catch (Exception ex) {
            log.warn("에러 수집 실패 - {}", ex.toString());
        }
    }

    private void simulateRandomError(int index) {
        switch (index % 3) {
            case 0 -> throw new NullPointerException("상품 정보가 null입니다 - productId: PRD-" + (2000 + index));
            case 1 -> throw new IllegalStateException("재고 부족 - 요청: 5, 잔여: 0, productId: PRD-" + (2000 + index));
            case 2 -> throw new RuntimeException("DB 커넥션 타임아웃 - pool exhausted (active: 50/50)");
        }
    }
}
