package com.railway.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 审计与安全服务启动入口。 */
@SpringBootApplication
public class AuditSecurityApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuditSecurityApplication.class, args);
    }
}
