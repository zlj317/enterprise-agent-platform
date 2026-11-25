package com.railway.agent.micro.gateway;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.micro.InternalHmac;
import com.railway.agent.micro.InternalHeaders;
import com.railway.agent.security.AuthUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** 网关验证持久会话，并把不可信浏览器身份头替换为下游可验证的 HMAC 身份。 */
@Component
public class GatewayAuthFilter implements GlobalFilter, Ordered {
    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v1/auth/tenants", "/api/v1/auth/login", "/api/v1/auth/sso", "/api/v1/auth/oauth/token");
    private final InternalHmac hmac;
    private final WebClient iam;
    private final ObjectMapper objectMapper;
    /** IAM 会话解析超时；超时按认证失败处理，避免请求无界等待。 */
    private final Duration iamTimeout;

    public GatewayAuthFilter(InternalHmac hmac, WebClient.Builder builder, ObjectMapper objectMapper,
                             @Value("${app.services.iam-service}") String iamUrl,
                             @Value("${app.gateway.iam-timeout-ms:10000}") long iamTimeoutMs) {
        this.hmac = hmac;
        this.iam = builder.baseUrl(iamUrl).build();
        this.objectMapper = objectMapper;
        this.iamTimeout = Duration.ofMillis(Math.max(1, iamTimeoutMs));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().pathWithinApplication().value();
        boolean signedFileContent = request.getMethod() == HttpMethod.GET
                && path.matches("/api/v1/files/\\d+/content");
        if (request.getMethod() == HttpMethod.OPTIONS || path.startsWith("/actuator/") || signedFileContent
                || PUBLIC_PATHS.contains(path)) {
            return chain.filter(exchange);
        }
        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return unauthorized(exchange);
        }
        String token = authorization.substring(7).trim();
        AuthUser system = hmac.systemUser(0);
        String resolvePath = "/internal/auth/resolve";
        return iam.post().uri(resolvePath)
                .headers(headers -> hmac.sign(system, "POST", resolvePath)
                        .forEach((name, values) -> values.forEach(value -> headers.set(name, value))))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(java.util.Map.of("token", token))
                .retrieve().bodyToMono(String.class)
                .timeout(iamTimeout)
                .onErrorMap(ex -> new IamResolutionException(ex))
                .flatMap(body -> authenticate(exchange, chain, request, path, token, body))
                .onErrorResume(IamResolutionException.class, ex -> unauthorized(exchange));
    }

    private Mono<Void> authenticate(ServerWebExchange exchange, GatewayFilterChain chain,
                                    ServerHttpRequest request, String path, String token, String body) {
        try {
            JsonNode data = objectMapper.readTree(body).path("data");
            if (data.isMissingNode() || data.isNull()) {
                return unauthorized(exchange);
            }
            AuthUser user = objectMapper.treeToValue(data, AuthUser.class);
            String downstreamPath = request.getURI().getRawPath()
                    + (request.getURI().getRawQuery() == null ? "" : "?" + request.getURI().getRawQuery());
            HttpHeaders headers = new HttpHeaders();
            headers.putAll(request.getHeaders());
            headers.remove(HttpHeaders.AUTHORIZATION);
            if ("/api/v1/auth/logout".equals(path)) {
                headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            }
            InternalHeaders.IDENTITY.forEach(headers::remove);
            hmac.sign(user, request.getMethod().name(), downstreamPath)
                    .forEach((name, values) -> values.forEach(value -> headers.set(name, value)));
            String traceId = request.getHeaders().getFirst(InternalHeaders.TRACE_ID);
            if (traceId == null || traceId.isBlank()) {
                traceId = UUID.randomUUID().toString().replace("-", "");
            }
            headers.set(InternalHeaders.TRACE_ID, traceId);
            ServerHttpRequest authenticated = request.mutate().headers(value -> {
                value.clear();
                value.putAll(headers);
            }).build();
            return chain.filter(exchange.mutate().request(authenticated).build());
        } catch (Exception ex) {
            return unauthorized(exchange);
        }
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String traceId = exchange.getRequest().getHeaders().getFirst(InternalHeaders.TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        exchange.getResponse().getHeaders().set(InternalHeaders.TRACE_ID, traceId);
        // 网关自治错误也使用共享响应契约，保留 traceId 和 timestamp。
        ApiResponse<Void> response = new ApiResponse<>(401,
                "Authentication required or session expired", null, traceId, Instant.now());
        byte[] body;
        try {
            body = objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8);
        } catch (Exception ex) {
            body = ("{\"code\":401,\"message\":\"Authentication required or session expired\",\"data\":null,\"traceId\":\""
                    + traceId + "\",\"timestamp\":\"" + Instant.now() + "\"}").getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return -100;
    }

    /** 仅标记 IAM 会话解析失败，避免把下游路由异常错误地转换为 401。 */
    private static final class IamResolutionException extends RuntimeException {
        private IamResolutionException(Throwable cause) {
            super(cause);
        }
    }
}
