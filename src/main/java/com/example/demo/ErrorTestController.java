package com.example.demo;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Slf4j
public class ErrorTestController {
    @GetMapping("/burst")
    public void burst(
            @RequestParam(defaultValue = "15") int count
    ) {
        for (int i = 1; i <= count; i++) {
            try {
                simulateRandomError(i);
            } catch (Exception e) {
                log.error("[{}/{}] 배치 처리 중 에러 발생 - itemId: ITEM-{}", i, count, 1000 + i, e);
            }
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

