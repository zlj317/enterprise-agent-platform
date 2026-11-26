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
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 为内部调用生成并校验带身份、时间戳和随机数的 HMAC-SHA-256 签名。 */
@Component
public class InternalHmac {
    /** 仅供本地演示使用；非演示模式会拒绝该默认值，强制部署方提供独立密钥。 */
    private static final String DEFAULT_SECRET = "microservice-local-demo-secret-change-me-0123456789";
    /** 身份文本使用 URL-safe Base64 编码，避免 Servlet 容器按 ISO-8859-1 重释中文字符。 */
    private static final String ENCODED_IDENTITY_PREFIX = "v1.";
    /** HMAC 密钥；只从配置注入，不写入日志、响应或数据库。 */
    private final String secret;
    /** 允许的时钟偏差窗口，同时作为 nonce 重放记录的有效期。 */
    private final long clockSkewSeconds;
    /** 进程内 nonce 缓存硬上限；达到上限时先清理过期记录，仍满则拒绝新请求。 */
    private final int maxNonces;
    /** 无显式过期时间的内部身份有效期。 */
    private final long identityTtlSeconds;
    /** nonce 到过期秒级时间戳的映射；判重、清理和插入必须同步完成。 */
    private final Map<String, Long> nonces = new ConcurrentHashMap<>();

    /** 校验部署密钥强度并限制运行边界，防止错误配置扩大重放窗口或耗尽进程内存。 */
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
        // 签名仍基于原始 Unicode 文本；仅传输层编码，确保不同 HTTP 客户端和服务容器结果一致。
        headers.set(InternalHeaders.USERNAME, encodeIdentity(identity.username()));
        headers.set(InternalHeaders.DISPLAY_NAME, encodeIdentity(identity.displayName()));
        headers.set(InternalHeaders.ROLE_CODES, encodeIdentity(identity.roleCodes()));
        headers.set(InternalHeaders.PERMISSIONS, encodeIdentity(String.join(",", identity.permissions())));
        headers.set(InternalHeaders.USER_EXPIRES, Long.toString(expires));
        return headers;
    }

    /** 校验 Servlet 请求签名和重放窗口，并恢复不可变认证主体。 */
    public AuthUser verify(HttpServletRequest request) {
        String method = request.getMethod();
        String path = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        long timestamp = number(request.getHeader(InternalHeaders.TIMESTAMP), InternalHeaders.TIMESTAMP);
        long now = Instant.now().getEpochSecond();
        // 使用区间比较而非 Math.abs，避免 Long.MIN_VALUE 参与减法时发生溢出而绕过时间窗校验。
        if (timestamp < now - clockSkewSeconds || timestamp > now + clockSkewSeconds) {
            throw ApiException.unauthorized("Internal request timestamp is outside the allowed window");
        }
        String nonce = request.getHeader(InternalHeaders.NONCE);
        if (nonce == null || nonce.isBlank()) {
            throw ApiException.unauthorized("Internal request nonce is required");
        }
        long userId = number(request.getHeader(InternalHeaders.USER_ID), InternalHeaders.USER_ID);
        long tenantId = number(request.getHeader(InternalHeaders.TENANT_ID), InternalHeaders.TENANT_ID);
        long expires = number(request.getHeader(InternalHeaders.USER_EXPIRES), InternalHeaders.USER_EXPIRES);
        String username = decodeIdentity(request.getHeader(InternalHeaders.USERNAME), InternalHeaders.USERNAME);
        String displayName = decodeIdentity(request.getHeader(InternalHeaders.DISPLAY_NAME), InternalHeaders.DISPLAY_NAME);
        String roleCodes = decodeIdentity(request.getHeader(InternalHeaders.ROLE_CODES), InternalHeaders.ROLE_CODES);
        String permissionsText = decodeIdentity(request.getHeader(InternalHeaders.PERMISSIONS), InternalHeaders.PERMISSIONS);
        String expected = signature(method, path, timestamp, nonce, userId, tenantId,
                username, displayName, roleCodes, permissionsText, expires);
        String supplied = request.getHeader(InternalHeaders.SIGNATURE);
        if (supplied == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII))) {
            throw ApiException.unauthorized("Invalid internal request signature");
        }
        if (expires < now) {
            throw ApiException.unauthorized("Internal identity has expired");
        }
        // 签名与有效期均通过后才占用 nonce；锁内完成清理、判重和写入，保证缓存容量硬约束。
        synchronized (nonces) {
            // 已使用的 nonce 优先按重放拒绝，即使缓存恰好已满也不改变错误的认证语义。
            if (nonces.containsKey(nonce)) {
                throw ApiException.unauthorized("Internal request nonce has already been used");
            }
            if (nonces.size() >= maxNonces) {
                nonces.entrySet().removeIf(entry -> entry.getValue() < now);
            }
            if (nonces.size() >= maxNonces) {
                throw ApiException.serviceUnavailable("Internal nonce cache capacity exhausted");
            }
            nonces.put(nonce, now + clockSkewSeconds);
        }
        List<String> permissions = permissionsText.isBlank()
                ? List.of() : Arrays.stream(permissionsText.split(",")).filter(value -> !value.isBlank()).toList();
        return new AuthUser(userId, tenantId, username, displayName, roleCodes, permissions, Instant.ofEpochSecond(expires));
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

    /** 严格解析数值身份头；缺失、空白或非数字统一返回 401，不泄露具体解析异常。 */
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

    /** 为每段追加字符长度前缀，确保不同字段边界在签名输入中无歧义。 */
    private String part(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        return text.length() + ":" + text;
    }

    /** 将缺失身份文本规范为空串，保证签名双方对 null 与空值采用相同编码。 */
    private String value(String text) {
        return text == null ? "" : text;
    }

    /** 将身份文本编码为 ASCII 安全头；空前值也保留明确编码，便于校验端统一还原。 */
    private String encodeIdentity(String text) {
        return ENCODED_IDENTITY_PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value(text).getBytes(StandardCharsets.UTF_8));
    }

    /** 还原身份文本；未带版本前缀的旧格式仍可按原字符串读取，支持滚动发布期间兼容。 */
    private String decodeIdentity(String text, String headerName) {
        if (text == null || text.isBlank()) {
            return "";
        }
        if (!text.startsWith(ENCODED_IDENTITY_PREFIX)) {
            return text;
        }
        try {
            return new String(Base64.getUrlDecoder().decode(text.substring(ENCODED_IDENTITY_PREFIX.length())),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw ApiException.unauthorized("Invalid internal identity encoding: " + headerName);
        }
    }

    /** 供调度器和内部客户端构造使用配置有效期的租户级系统身份。 */
    public AuthUser systemUser(long tenantId) {
        return new AuthUser(0, tenantId, "system", "System", "SYSTEM", List.of("*:*:*"),
                Instant.now().plusSeconds(identityTtlSeconds));
    }
}
