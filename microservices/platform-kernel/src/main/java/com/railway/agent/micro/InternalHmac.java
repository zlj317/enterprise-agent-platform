package com.railway.agent.micro;

import com.railway.agent.common.ApiException;
import com.railway.agent.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 为内部调用生成并校验带身份、时间戳和随机数的 HMAC-SHA-256 签名。 */
@Component
public class InternalHmac {
    private static final String DEFAULT_SECRET = "microservice-local-demo-secret-change-me-0123456789";
    private final String secret;
    /** 允许的时钟偏差窗口，同时作为 nonce 重放记录的有效期。 */
    private final long clockSkewSeconds;
    /** 进程内 nonce 缓存上限，超过后清理过期记录。 */
    private final int maxNonces;
    /** 无显式过期时间的内部身份有效期。 */
    private final long identityTtlSeconds;
    private final Map<String, Long> nonces = new ConcurrentHashMap<>();

    public InternalHmac(@Value("${app.internal.secret:microservice-local-demo-secret-change-me-0123456789}") String secret,
                        @Value("${app.demo-mode:true}") boolean demoMode,
                        @Value("${app.internal.clock-skew-seconds:300}") long clockSkewSeconds,
                        @Value("${app.internal.max-nonces:10000}") int maxNonces,
                        @Value("${app.internal.identity-ttl-seconds:300}") long identityTtlSeconds) {
        if (!demoMode && (secret == null || secret.length() < 32 || DEFAULT_SECRET.equals(secret))) {
            throw new IllegalStateException("INTERNAL_SIGNING_SECRET must be set to at least 32 characters outside demo mode");
        }
        this.secret = secret == null || secret.isBlank() ? DEFAULT_SECRET : secret;
        this.clockSkewSeconds = Math.max(1, clockSkewSeconds);
        this.maxNonces = Math.max(1, maxNonces);
        this.identityTtlSeconds = Math.max(1, identityTtlSeconds);
    }

    /** 为当前用户和确定性请求路径生成下游服务需要的全部身份头。 */
    public HttpHeaders sign(AuthUser user, String method, String path) {
        AuthUser identity = user == null ? systemUser(0) : user;
        long timestamp = Instant.now().getEpochSecond();
        String nonce = UUID.randomUUID().toString().replace("-", "");
        long expires = identity.expiresAt() == null ? Instant.now().plusSeconds(identityTtlSeconds).getEpochSecond() : identity.expiresAt().getEpochSecond();
        String signature = signature(method, path, timestamp, nonce, identity.userId(), identity.tenantId(),
                identity.username(), identity.displayName(), identity.roleCodes(), String.join(",", identity.permissions()), expires);
        HttpHeaders headers = new HttpHeaders();
        headers.set(InternalHeaders.TIMESTAMP, Long.toString(timestamp));
        headers.set(InternalHeaders.NONCE, nonce);
        headers.set(InternalHeaders.SIGNATURE, signature);
        headers.set(InternalHeaders.USER_ID, Long.toString(identity.userId()));
        headers.set(InternalHeaders.TENANT_ID, Long.toString(identity.tenantId()));
        headers.set(InternalHeaders.USERNAME, identity.username());
        headers.set(InternalHeaders.DISPLAY_NAME, identity.displayName());
        headers.set(InternalHeaders.ROLE_CODES, identity.roleCodes());
        headers.set(InternalHeaders.PERMISSIONS, String.join(",", identity.permissions()));
        headers.set(InternalHeaders.USER_EXPIRES, Long.toString(expires));
        return headers;
    }

    /** 校验 Servlet 请求签名和重放窗口，并恢复不可变认证主体。 */
    public AuthUser verify(HttpServletRequest request) {
        String method = request.getMethod();
        String path = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        long timestamp = number(request.getHeader(InternalHeaders.TIMESTAMP), InternalHeaders.TIMESTAMP);
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - timestamp) > clockSkewSeconds) {
            throw ApiException.unauthorized("Internal request timestamp is outside the allowed window");
        }
        String nonce = request.getHeader(InternalHeaders.NONCE);
        if (nonce == null || nonce.isBlank()) {
            throw ApiException.unauthorized("Internal request nonce is required");
        }
        long userId = number(request.getHeader(InternalHeaders.USER_ID), InternalHeaders.USER_ID);
        long tenantId = number(request.getHeader(InternalHeaders.TENANT_ID), InternalHeaders.TENANT_ID);
        long expires = number(request.getHeader(InternalHeaders.USER_EXPIRES), InternalHeaders.USER_EXPIRES);
        String expected = signature(method, path, timestamp, nonce, userId, tenantId,
                request.getHeader(InternalHeaders.USERNAME), request.getHeader(InternalHeaders.DISPLAY_NAME), request.getHeader(InternalHeaders.ROLE_CODES),
                request.getHeader(InternalHeaders.PERMISSIONS), expires);
        String supplied = request.getHeader(InternalHeaders.SIGNATURE);
        if (supplied == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII))) {
            throw ApiException.unauthorized("Invalid internal request signature");
        }
        // 签名验证通过后才占用 nonce，避免无效请求提前消耗合法请求的重放窗口。
        Long previous = nonces.putIfAbsent(nonce, now + clockSkewSeconds);
        if (previous != null) {
            throw ApiException.unauthorized("Internal request nonce has already been used");
        }
        if (nonces.size() > maxNonces) {
            nonces.entrySet().removeIf(entry -> entry.getValue() < now);
        }
        if (expires < now) {
            throw ApiException.unauthorized("Internal identity has expired");
        }
        List<String> permissions = request.getHeader(InternalHeaders.PERMISSIONS) == null || request.getHeader(InternalHeaders.PERMISSIONS).isBlank()
                ? List.of() : Arrays.stream(request.getHeader(InternalHeaders.PERMISSIONS).split(",")).filter(value -> !value.isBlank()).toList();
        return new AuthUser(userId, tenantId, value(request.getHeader(InternalHeaders.USERNAME)), value(request.getHeader(InternalHeaders.DISPLAY_NAME)),
                value(request.getHeader(InternalHeaders.ROLE_CODES)), permissions, Instant.ofEpochSecond(expires));
    }

    /** 计算规范化签名；每段使用长度前缀，避免身份文本中的分隔符造成歧义。 */
    public String signature(String method, String path, long timestamp, String nonce, long userId, long tenantId,
                            String username, String displayName, String roleCodes, String permissions, long expires) {
        String canonical = part(method) + part(path) + part(timestamp) + part(nonce) + part(userId) + part(tenantId)
                + part(username) + part(displayName) + part(roleCodes) + part(permissions) + part(expires);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to sign internal request", ex);
        }
    }

    private long number(String value, String name) {
        try {
            if (value == null || value.isBlank()) {
                throw new NumberFormatException();
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw ApiException.unauthorized("Invalid internal header: " + name);
        }
    }

    private String part(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        return text.length() + ":" + text;
    }

    private String value(String text) {
        return text == null ? "" : text;
    }

    /** 供调度器和内部客户端构造使用配置有效期的租户级系统身份。 */
    public AuthUser systemUser(long tenantId) {
        return new AuthUser(0, tenantId, "system", "System", "SYSTEM", List.of("*:*:*"),
                Instant.now().plusSeconds(identityTtlSeconds));
    }
}
