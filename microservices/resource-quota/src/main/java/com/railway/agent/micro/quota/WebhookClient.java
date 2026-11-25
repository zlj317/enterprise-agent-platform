package com.railway.agent.micro.quota;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

/** 独立管理的 Webhook 测试 HTTP 客户端。 */
@Component
public class WebhookClient {
    /** JSON 请求序列化。 */
    private final ObjectMapper objectMapper;
    /** 请求绝对超时。 */
    private final Duration requestTimeout;
    /** 复用连接超时受限的客户端。 */
    private final HttpClient httpClient;

    /** 注入序列化器和可配置超时。 */
    public WebhookClient(ObjectMapper objectMapper,
                         @Value("${app.webhook.connect-timeout-ms:2000}") int connectTimeoutMs,
                         @Value("${app.webhook.request-timeout-ms:5000}") int requestTimeoutMs) {
        this.objectMapper = objectMapper;
        this.requestTimeout = Duration.ofMillis(Math.max(requestTimeoutMs, 1));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(connectTimeoutMs, 1))).build();
    }

    /** 发送测试事件；演示示例域名不访问外网，网络失败转换为可审计结果。 */
    public Delivery deliver(Map<String, Object> webhook, long tenantId) {
        String url = String.valueOf(webhook.get("url"));
        if (url.contains("example")) {
            return new Delivery(true, 200);
        }
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "event", "webhook.test", "tenantId", tenantId, "timestamp", LocalDateTime.now().toString()));
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(requestTimeout)
                    .header("Content-Type", "application/json")
                    .header("X-Webhook-Secret", String.valueOf(webhook.get("secret")))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return new Delivery(response.statusCode() < 500, response.statusCode());
        } catch (Exception ex) {
            return new Delivery(false, 0);
        }
    }

    /** Webhook 测试结果，状态 0 表示连接或请求失败。 */
    public record Delivery(boolean success, int status) {}
}
