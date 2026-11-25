package com.railway.agent.common;

import com.railway.agent.security.AuthUser;

/**
 * 内部接口共用的租户边界校验。
 *
 * <p>浏览器租户永远来自认证主体；内部接口即使收到 tenantId，也必须与签名身份一致。
 * 统一在这里失败关闭，避免各 Controller 复制校验或误用请求参数覆盖身份。</p>
 */
public final class TenantGuard {
    /** 工具类不允许实例化。 */
    private TenantGuard() {
    }

    /** 校验内部请求租户与签名身份一致，否则返回不泄露资源信息的 403。 */
    public static void requireSameTenant(AuthUser user, long tenantId, String domain) {
        if (user == null) {
            throw ApiException.unauthorized("Authentication required");
        }
        if (user.tenantId() != tenantId) {
            throw ApiException.forbidden(domain + " tenant mismatch");
        }
    }
}
