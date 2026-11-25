package com.railway.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 资源与配额服务启动入口。 */
@SpringBootApplication
public class ResourceQuotaApplication {
    public static void main(String[] args) {
        SpringApplication.run(ResourceQuotaApplication.class, args);
    }
}
