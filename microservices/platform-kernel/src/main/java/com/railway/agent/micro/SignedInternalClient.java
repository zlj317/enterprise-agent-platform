package com.railway.agent.micro;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.CurrentUserContext;
import com.railway.agent.security.AuthUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** 使用 JDK HttpClient 和共享 HMAC 端口调用其他微服务，统一转换标准错误信封。 */
@Component
public class SignedInternalClient {
    /** 部署环境是内部服务地址的唯一来源，禁止在代码中写死下游主机。 */
    private final Environment environment;
    /** 共享签名器为每次调用生成时间戳、nonce 和 ASCII 安全身份头。 */
    private final InternalHmac hmac;
    /** 共享 Jackson 3 映射器负责 UTF-8 JSON 与标准响应信封解析。 */
    private final ObjectMapper objectMapper;
    /** 内部调用连接和请求超时，避免故障服务长期占用业务线程。 */
    private final HttpClient httpClient;
    /** 单次内部请求的最长等待时间。 */
    private final Duration requestTimeout;

    /** 注入服务发现配置、签名与序列化能力，并建立带连接超时的复用客户端。 */
    public SignedInternalClient(Environment environment, InternalHmac hmac, ObjectMapper objectMapper,
                                @Value("${app.internal.connect-timeout-ms:3000}") int connectTimeoutMs,
                                @Value("${app.internal.request-timeout-ms:30000}") int requestTimeoutMs) {
        this.environment = environment;
        this.hmac = hmac;
        this.objectMapper = objectMapper;
        this.requestTimeout = Duration.ofMillis(Math.max(1, requestTimeoutMs));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1, connectTimeoutMs))).build();
    }

    /** 以当前调用身份发送内部 POST，并仅返回标准信封中的 data。 */
    public <T> T post(String service, String path, Object body, Class<T> type) {
        return send(service, "POST", path, body, type);
    }

    /** 以当前调用身份发送无请求体的内部 GET，并仅返回标准信封中的 data。 */
    public <T> T get(String service, String path, Class<T> type) {
        return send(service, "GET", path, null, type);
    }

    /** 为动态投影调用提供 Map 便捷入口，不改变底层类型转换与错误语义。 */
    public Map<String, Object> postMap(String service, String path, Object body) {
        return post(service, path, body, Map.class);
    }

    /** 为动态查询调用提供 Map 便捷入口，不改变底层类型转换与错误语义。 */
    public Map<String, Object> getMap(String service, String path) {
        return get(service, path, Map.class);
    }

    /** 调度器按事件中的租户发送系统身份，而不是复用线程池上一个请求的用户。 */
    public <T> T postAs(String service, String path, Object body, long tenantId, Class<T> type) {
        return send(service, "POST", path, body, type, hmac.systemUser(tenantId));
    }

    /** 从线程上下文提取用户身份；后台调用没有用户时降级为受租户约束的系统身份。 */
    private <T> T send(String service, String method, String path, Object body, Class<T> type) {
        AuthUser user = CurrentUserContext.get();
        return send(service, method, path, body, type, user == null ? hmac.systemUser(0) : user);
    }

    /** 统一完成服务地址解析、HMAC 签名、trace 传播、超时调用与标准错误映射。 */
    private <T> T send(String service, String method, String path, Object body, Class<T> type, AuthUser user) {
        // 服务地址必须由部署配置提供，避免代码中的默认地址掩盖环境配置错误。
        String baseUrl = environment.getProperty("app.services." + service);
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new ApiException(500, "Missing internal service URL: " + service);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/+$", "") + path))
                .timeout(requestTimeout).header("Accept", MediaType.APPLICATION_JSON_VALUE);
        hmac.sign(user, method, path).forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
        String trace = com.railway.agent.common.TraceContext.current();
        if (trace != null) {
            builder.header(InternalHeaders.TRACE_ID, trace);
        }
        if (body != null) {
            builder.header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofString(write(body)));
        } else {
            builder.GET();
        }
        try {
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode root = response.body().isBlank() ? null : objectMapper.readTree(response.body());
            if (response.statusCode() < 200 || response.statusCode() >= 300 || root == null || root.path("code").asInt() != 0) {
                int code = response.statusCode();
                String message = "Internal service request failed";
                if (root != null && root.hasNonNull("message")) {
                    message = root.path("message").asString();
                    if (root.hasNonNull("code")) {
                        code = root.path("code").asInt();
                    }
                }
                throw new ApiException(code >= 400 ? code : 502, message);
            }
            JsonNode data = root.get("data");
            if (data == null || data.isNull()) {
                return null;
            }
            return objectMapper.convertValue(data, type);
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(502, "Unable to reach internal service: " + service);
        }
    }

    /** 序列化内部请求体；映射失败属于本地配置或契约错误，不暴露给下游。 */
    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new ApiException(500, "Unable to serialize internal request");
        }
    }

}
