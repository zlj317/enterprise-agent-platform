package com.railway.agent.security;

import com.railway.agent.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 两套部署共用的权限码授权服务。
 *
 * <p>Token 权限用于常见快速路径，数据库角色权限使用短时进程缓存；缓存只能由可信服务端
 * 在角色变更后失效。数据范围方法只返回部门限制，具体 Repository 仍必须把限制应用进 SQL。</p>
 */
@Service
public class PermissionService {
    /** 单个用户和权限码构成独立缓存键。 */
    private record CacheKey(long userId, String code) {}
    /** 同时保存判定结果和绝对过期时间，避免缓存永久有效。 */
    private record CacheValue(boolean allowed, long expiresAt) {}
    /** 查询角色权限与数据范围。 */
    private final JdbcTemplate jdbc;
    /** 用户权限判定缓存。 */
    private final Map<CacheKey, CacheValue> cache = new ConcurrentHashMap<>();
    /** 缓存有效期，可由配置文件按环境调整。 */
    private final long cacheMillis;

    /** 测试及显式构造场景使用五分钟默认值。 */
    public PermissionService(JdbcTemplate jdbc) {
        this(jdbc, 5);
    }

    /** 注入数据库访问器和缓存时间；非法配置在启动阶段直接失败。 */
    @Autowired
    public PermissionService(JdbcTemplate jdbc, @Value("${app.permission.cache-minutes:5}") int cacheMinutes) {
        if (cacheMinutes < 1) {
            throw new IllegalArgumentException("app.permission.cache-minutes must be positive");
        }
        this.jdbc = jdbc;
        this.cacheMillis = Duration.ofMinutes(cacheMinutes).toMillis();
    }

    /** 依次判断 Token 权限、超级管理员、缓存和数据库角色权限。 */
    public boolean has(AuthUser user, String code) {
        if (user == null) {
            return false;
        }
        if (user.isSuperAdmin() || user.permissions().contains(code)) {
            return true;
        }
        CacheKey key = new CacheKey(user.userId(), code);
        CacheValue cached = cache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && cached.expiresAt() > now) {
            return cached.allowed();
        }
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_user_role ur JOIN sys_role_perm rp ON ur.role_id=rp.role_id
                JOIN sys_perm p ON rp.perm_id=p.perm_id WHERE ur.user_id=? AND p.perm_code=?
                """, Long.class, user.userId(), code);
        boolean allowed = count != null && count > 0;
        cache.put(key, new CacheValue(allowed, now + cacheMillis));
        return allowed;
    }

    /** 强制校验认证、审计员只读策略和动作权限。 */
    public void require(AuthUser user, String code) {
        if (user == null) {
            throw ApiException.unauthorized("Authentication required");
        }
        if (user.isAuditor() && !code.startsWith("audit:") && !code.startsWith("risk:") && !code.equals("usage:view")) {
            throw ApiException.forbidden("Auditor accounts are read-only");
        }
        if (!has(user, code)) {
            throw ApiException.forbidden("Missing permission: " + code);
        }
    }

    /** 查询用户通过角色获得的去重数据范围类型。 */
    public List<String> dataScopes(AuthUser user) {
        return jdbc.queryForList("""
                SELECT ds.scope_type FROM sys_user_role ur JOIN sys_data_scope ds ON ur.role_id=ds.role_id
                WHERE ur.user_id=? GROUP BY ds.scope_type
                """, String.class, user.userId());
    }

    /** 查询限制 DEPT_AND_CHILD 访问的部门路径前缀。 */
    public List<String> departmentPaths(AuthUser user) {
        return jdbc.queryForList("""
                SELECT ds.scope_value FROM sys_user_role ur JOIN sys_data_scope ds ON ur.role_id=ds.role_id
                WHERE ur.user_id=? AND ds.scope_type='DEPT_AND_CHILD'
                """, String.class, user.userId());
    }

    /** 角色或权限变更后立即清除该用户的全部缓存判定。 */
    public void invalidate(long userId) {
        cache.keySet().removeIf(key -> key.userId() == userId);
    }
}
