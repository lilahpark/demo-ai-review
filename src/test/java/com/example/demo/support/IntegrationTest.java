package com.example.demo.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Testcontainers MySQL 8.4 위에서 전체 컨텍스트를 띄우는 통합 테스트용 어노테이션.
 * DB_PASSWORD 는 application.yaml 의 플레이스홀더를 채우기 위한 더미 값이다
 * (실제 접속 정보는 @ServiceConnection 이 컨테이너 값으로 덮어쓴다).
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "DB_PASSWORD=unused")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
public @interface IntegrationTest {
}
