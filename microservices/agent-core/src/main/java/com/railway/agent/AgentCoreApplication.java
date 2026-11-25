package com.railway.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Agent 核心微服务启动入口。 */
@SpringBootApplication
public class AgentCoreApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentCoreApplication.class, args);
    }
}
