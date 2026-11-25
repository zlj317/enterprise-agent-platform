package com.railway.agent.security;

import java.util.Map;

/**
 * 两套部署共用的审计端口。
 *
 * <p>单体使用本地哈希链实现；微服务版由 audit-security 提供本地实现，其他服务使用
 * 签名 HTTP 适配器。业务服务只依赖该接口，不关心审计存储位置。</p>
 */
public interface AuditService {
    /** 记录已认证用户操作；调用方必须提前脱敏 detail。 */
    void record(AuthUser user, String action, String resourceType, String resourceId, Map<String, Object> detail);

    /** 记录定时任务或系统操作，用户 ID 固定为 0。 */
    void recordSystem(long tenantId, String action, String resourceType, String resourceId, Map<String, Object> detail);

    /** 重算指定租户的审计哈希链并返回完整性结果。 */
    Map<String, Object> verify(long tenantId);
}
