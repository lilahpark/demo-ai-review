package com.example.demo.error;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class ErrorCollectController {

    private final ErrorCollectService service;

    @PostMapping("/api/errors")
    public CollectResult collect(@RequestBody ErrorReport report) {
        if (report.exceptionClass() == null || report.exceptionClass().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "exceptionClass 는 필수입니다");
        }
        return service.collect(report);
    }
}
