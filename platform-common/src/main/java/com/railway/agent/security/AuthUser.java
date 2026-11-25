package com.railway.agent.security;

import java.time.Instant;
import java.util.List;

/**
 * 控制器、服务、网关和后台线程共享的不可变认证主体。
 *
 * @param userId 本地用户 ID；OAuth 客户端和系统任务使用 0
 * @param tenantId 该主体有权访问的资源租户
 * @param username 登录名或 OAuth 客户端编码
 * @param displayName 便于审计和界面展示的身份名称
 * @param roleCodes 签发身份时捕获的角色编码
 * @param permissions 签发身份时捕获的权限码或 scope
 * @param expiresAt 身份绝对过期时间
 */
public record AuthUser(long userId, long tenantId, String username, String displayName,
                       String roleCodes, List<String> permissions, Instant expiresAt) {
    /** 平台超级管理员拥有跨租户管理能力。 */
    public boolean isSuperAdmin() {
        return roleCodes != null && roleCodes.contains("SUPER_ADMIN");
    }

    /** 审计员默认只读，超级管理员不会被审计员策略限制。 */
    public boolean isAuditor() {
        return roleCodes != null && roleCodes.contains("AUDITOR") && !isSuperAdmin();
    }
}
