package com.example.demo.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    /** 컨텍스트가 여러 개(@MockitoBean 등)여도 컨테이너는 JVM 당 하나만 띄운다. 종료는 Ryuk 이 맡는다. */
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci");

    @Bean(destroyMethod = "")
    @ServiceConnection
    MySQLContainer mysql() {
        MYSQL.start();   // 이미 떠 있으면 아무 일도 하지 않는다
        return MYSQL;
    }
}
