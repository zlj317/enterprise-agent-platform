package com.railway.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** MCP 工具总线启动入口。 */
@SpringBootApplication
public class McpBusApplication {
    public static void main(String[] args) {
        SpringApplication.run(McpBusApplication.class, args);
    }
}
