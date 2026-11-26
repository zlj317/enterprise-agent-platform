package com.railway.agent.security;

import com.railway.agent.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

/** 使用 sys_auth_session 持久化不透明会话的 IAM 认证服务。 */
@Service
public class AuthService implements AuthOperations {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final int tokenTtlHours;
    private final int maxAttempts;
    private final int lockMinutes;

    public AuthService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, AuditService audit,
                       @Value("${app.auth.token-ttl-hours:12}") int tokenTtlHours,
                       @Value("${app.auth.max-login-attempts:5}") int maxAttempts,
                       @Value("${app.auth.lock-minutes:15}") int lockMinutes) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.tokenTtlHours = tokenTtlHours;
        this.maxAttempts = maxAttempts;
        this.lockMinutes = lockMinutes;
    }

    public List<Map<String, Object>> tenants() {
        return jdbc.queryForList("SELECT tenant_id, tenant_code, tenant_name, status, plan_level FROM sys_tenant WHERE del_flag=0 ORDER BY tenant_id");
    }

    public LoginResult login(LoginRequest request) {
        Long tenantId = request.tenantId();
        if (tenantId == null && request.tenantCode() != null && !request.tenantCode().isBlank()) {
            tenantId = jdbc.queryForObject("SELECT tenant_id FROM sys_tenant WHERE tenant_code=? AND del_flag=0", Long.class, request.tenantCode());
        }
        if (tenantId == null) {
            tenantId = jdbc.queryForObject("SELECT MIN(tenant_id) FROM sys_tenant WHERE del_flag=0 AND status=1", Long.class);
        }
        if (tenantId == null) {
            throw ApiException.unauthorized("No active tenant is available");
        }
        List<Map<String, Object>> users = jdbc.queryForList("SELECT * FROM sys_user WHERE username=? AND tenant_id=? AND del_flag=0", request.username(), tenantId);
        if (users.isEmpty()) {
            audit.recordSystem(tenantId, "LOGIN_FAILED", "USER", request.username(), Map.of("reason", "account not found"));
            throw ApiException.unauthorized("Invalid username or password");
        }
        Map<String, Object> row = users.get(0);
        // 不同 JDBC 驱动可能返回 Timestamp 或 LocalDateTime，统一转为绝对时间再比较，避免锁定策略失效。
        Instant accountLockedUntil = instant(row.get("locked_until"));
        if (accountLockedUntil != null && accountLockedUntil.isAfter(Instant.now())) {
            throw ApiException.forbidden("Account is temporarily locked. Try again later.");
        }
        if (!"1".equals(String.valueOf(row.get("status")))) {
            throw ApiException.forbidden("Account is disabled");
        }
        if (!passwordEncoder.matches(request.password(), String.valueOf(row.get("password")))) {
            int attempts = ((Number) row.getOrDefault("login_fail_count", 0)).intValue() + 1;
            // 锁定时间与会话过期时间统一按 UTC 存储，避免服务器时区影响安全判定。
            LocalDateTime lockedUntil = attempts >= maxAttempts
                    ? LocalDateTime.ofInstant(Instant.now().plusSeconds(lockMinutes * 60L), ZoneOffset.UTC) : null;
            jdbc.update("UPDATE sys_user SET login_fail_count=?, locked_until=? WHERE user_id=?", attempts, lockedUntil, row.get("user_id"));
            audit.recordSystem(tenantId, "LOGIN_FAILED", "USER", request.username(), Map.of("attempts", attempts));
            throw ApiException.unauthorized(attempts >= maxAttempts ? "Too many failed attempts. Account locked for " + lockMinutes + " minutes." : "Invalid username or password");
        }
        jdbc.update("UPDATE sys_user SET login_fail_count=0, locked_until=NULL, last_login_time=? WHERE user_id=?", LocalDateTime.now(), row.get("user_id"));
        AuthUser user = buildUser(row, Instant.now().plusSeconds(tokenTtlHours * 3600L));
        String token = issue(user);
        audit.record(user, "LOGIN", "USER", String.valueOf(user.userId()), Map.of("ip", "web"));
        return new LoginResult(token, user, tenants());
    }

    public LoginResult sso(SsoRequest request) {
        String username = switch (request.code() == null ? "" : request.code()) {
            case "railway-admin", "oidc-demo" -> "admin";
            case "railway-teacher" -> "teacher";
            case "railway-student" -> "student";
            default -> "teacher";
        };
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM sys_user WHERE username=? AND tenant_id=? AND del_flag=0 AND status=1", username, request.tenantId());
        AuthUser user = buildUser(row, Instant.now().plusSeconds(tokenTtlHours * 3600L));
        String token = issue(user);
        audit.record(user, "SSO_LOGIN", "USER", String.valueOf(user.userId()), Map.of("provider", "demo-oidc"));
        return new LoginResult(token, user, tenants());
    }

    public OAuthTokenResponse clientToken(Long tenantId, String clientCode, String clientSecret) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM sys_oauth_client WHERE client_code=? AND (? IS NULL OR tenant_id=?) AND del_flag=0",
                clientCode, tenantId, tenantId);
        if (rows.isEmpty()) {
            throw ApiException.unauthorized("Invalid OAuth client credentials");
        }
        Map<String, Object> client = rows.get(0);
        if (((Number) client.getOrDefault("status", 0)).intValue() != 1
                || !passwordEncoder.matches(clientSecret, String.valueOf(client.get("client_secret")))) {
            throw ApiException.unauthorized("Invalid OAuth client credentials");
        }
        List<String> scopes = Arrays.stream(String.valueOf(client.getOrDefault("scopes", "")).split(","))
                .map(String::trim).filter(scope -> !scope.isEmpty()).map(this::normalizeScope).toList();
        Instant expiresAt = Instant.now().plusSeconds(tokenTtlHours * 3600L);
        AuthUser user = new AuthUser(0L, ((Number) client.get("tenant_id")).longValue(), clientCode,
                String.valueOf(client.get("client_name")), "OAUTH_CLIENT", scopes, expiresAt);
        String token = issue(user);
        jdbc.update("UPDATE sys_oauth_client SET last_used_time=? WHERE client_id=?", LocalDateTime.now(), client.get("client_id"));
        audit.record(user, "OAUTH_TOKEN", "OAUTH_CLIENT", clientCode, Map.of("scopes", scopes));
        return new OAuthTokenResponse(token, "Bearer", tokenTtlHours * 3600L, user);
    }

    public AuthUser resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM sys_auth_session WHERE token_hash=? AND del_flag=0", hash(token));
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        // 会话时间按 UTC 持久化；兼容各数据库驱动返回的 JDBC 时间类型。
        Instant expires = instant(row.get("expires_at"));
        if (expires.isBefore(Instant.now())) {
            jdbc.update("UPDATE sys_auth_session SET del_flag=1,update_time=? WHERE token_hash=?", LocalDateTime.now(), hash(token));
            return null;
        }
        if (((Number) row.get("user_id")).longValue() != 0) {
            Long status = jdbc.queryForObject("SELECT status FROM sys_user WHERE user_id=? AND del_flag=0", Long.class, row.get("user_id"));
            if (status == null || status != 1) {
                return null;
            }
        }
        List<String> permissions = Arrays.stream(String.valueOf(row.get("permissions")).split(","))
                .filter(value -> !value.isBlank()).toList();
        return new AuthUser(((Number) row.get("user_id")).longValue(), ((Number) row.get("tenant_id")).longValue(),
                String.valueOf(row.get("username")), String.valueOf(row.get("display_name")),
                String.valueOf(row.get("role_codes")), permissions, expires);
    }

    public void logout(String token) {
        AuthUser user = resolve(token);
        if (user != null) {
            jdbc.update("UPDATE sys_auth_session SET del_flag=1,update_time=? WHERE token_hash=?", LocalDateTime.now(), hash(token));
            audit.record(user, "LOGOUT", "USER", String.valueOf(user.userId()), Map.of());
        }
    }

    public List<Map<String, Object>> permissions(AuthUser user) {
        if (user.userId() == 0L) {
            return user.permissions().stream().map(code -> Map.<String, Object>of("perm_code", code, "perm_name", code, "module", "oauth", "type", "SCOPE")).toList();
        }
        return jdbc.queryForList("""
                SELECT p.perm_code, p.perm_name, p.module, p.type
                FROM sys_user_role ur JOIN sys_role_perm rp ON ur.role_id=rp.role_id
                JOIN sys_perm p ON rp.perm_id=p.perm_id WHERE ur.user_id=? ORDER BY p.module, p.perm_code
                """, user.userId());
    }

    public AuthUser buildUser(Map<String, Object> row, Instant expiresAt) {
        long userId = ((Number) row.get("user_id")).longValue();
        long tenantId = ((Number) row.get("tenant_id")).longValue();
        List<String> roles = jdbc.queryForList("SELECT r.role_code FROM sys_user_role ur JOIN sys_role r ON ur.role_id=r.role_id WHERE ur.user_id=?", String.class, userId);
        List<String> perms = jdbc.queryForList("""
                SELECT p.perm_code FROM sys_user_role ur JOIN sys_role_perm rp ON ur.role_id=rp.role_id
                JOIN sys_perm p ON rp.perm_id=p.perm_id WHERE ur.user_id=?
                """, String.class, userId);
        if (roles.contains("SUPER_ADMIN")) {
            perms = new ArrayList<>(perms);
            perms.add("*:*:*");
        }
        return new AuthUser(userId, tenantId, String.valueOf(row.get("username")), String.valueOf(row.get("display_name")),
                String.join(",", roles), perms, expiresAt);
    }

    private String issue(AuthUser user) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO sys_auth_session(token_hash,tenant_id,user_id,username,display_name,role_codes,permissions,
                expires_at,last_seen_time,create_time,update_time,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,0)
                """, hash(token), user.tenantId(), user.userId(), user.username(), user.displayName(), user.roleCodes(),
                String.join(",", user.permissions()), LocalDateTime.ofInstant(user.expiresAt(), ZoneOffset.UTC), now, now, now);
        return token;
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 将 JDBC 时间值统一转为 UTC 绝对时间；无时区 LocalDateTime 按项目约定的 UTC 解释。 */
    private Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Timestamp timestamp) {
            // TIMESTAMP 字段按 UTC 年月日写入，避免 JVM 默认时区再次偏移会话过期时间。
            return timestamp.toLocalDateTime().toInstant(ZoneOffset.UTC);
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toInstant(ZoneOffset.UTC);
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        throw new IllegalStateException("Unsupported JDBC timestamp type: " + value.getClass().getName());
    }

    private String normalizeScope(String scope) {
        return switch (scope) {
            case "agent:chat" -> "chat:use";
            case "runs:read" -> "monitor:run:view";
            case "usage:read" -> "usage:view";
            case "reports:read" -> "report:view";
            default -> scope;
        };
    }
}
