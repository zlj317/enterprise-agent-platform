package com.railway.agent.micro.gateway;

import com.railway.agent.micro.InternalHmac;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.cloud.client.discovery.composite.CompositeDiscoveryClientAutoConfiguration;
import org.springframework.cloud.client.discovery.composite.reactive.ReactiveCompositeDiscoveryClientAutoConfiguration;
import org.springframework.cloud.client.discovery.simple.SimpleDiscoveryClientAutoConfiguration;
import org.springframework.cloud.client.discovery.simple.reactive.SimpleReactiveDiscoveryClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.reactive.function.client.WebClient;

/** 微服务统一入口；仅保留响应式 Web 栈，不启动领域数据库。 */
@SpringBootApplication(scanBasePackages = "com.railway.agent.micro.gateway", exclude = {
        DataSourceAutoConfiguration.class,
        SimpleDiscoveryClientAutoConfiguration.class,
        SimpleReactiveDiscoveryClientAutoConfiguration.class,
        CompositeDiscoveryClientAutoConfiguration.class,
        ReactiveCompositeDiscoveryClientAutoConfiguration.class
})
@Import(InternalHmac.class)
public class GatewayApplication {
    /**
     * 提供网关认证过滤器使用的响应式 HTTP 客户端构建器。
     *
     * <p>显式定义 Bean 避免依赖不同 Spring Boot 小版本的 WebClient 自动配置差异；
     * 具体 IAM 地址和超时仍由过滤器按部署配置设置。</p>
     */
    @Bean
    WebClient.Builder webClientBuilder() {
        return WebClient.builder();
    }

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
