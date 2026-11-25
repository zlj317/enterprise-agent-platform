package com.railway.agent.micro.audit;

import com.railway.agent.common.ConsumedEventRepository;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.LocalAuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 内部审计事件接收与完整性校验服务。
 *
 * <p>事件去重标记与审计写入处于同一事务；重复投递直接成功返回，不重复改变哈希链。</p>
 */
@Service
public class InternalAuditService {
    /** 消费者名称，作为事件去重键的一部分。 */
    private static final String CONSUMER = "audit-security";
    /** 本地审计哈希链能力。 */
    private final LocalAuditService audit;
    /** 共享事件消费记录。 */
    private final ConsumedEventRepository consumedEvents;

    /** 注入审计服务和公共去重仓库。 */
    public InternalAuditService(LocalAuditService audit, ConsumedEventRepository consumedEvents) {
        this.audit = audit;
        this.consumedEvents = consumedEvents;
    }

    /** 校验租户、幂等写入审计并记录事件已消费。 */
    @Transactional
    public void record(AuthUser user, long eventId, long tenantId, long userId, String action,
                       String resourceType, String resourceId, Map<String, Object> detail, String source) {
        TenantGuard.requireSameTenant(user, tenantId, "Audit");
        if (consumedEvents.isConsumed(CONSUMER, eventId)) {
            return;
        }
        audit.recordEvent(tenantId, userId, action, resourceType, resourceId, detail, source);
        consumedEvents.markConsumed(CONSUMER, tenantId, eventId);
    }

    /** 校验租户后验证审计哈希链。 */
    public Map<String, Object> verify(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Audit");
        return audit.verify(tenantId);
    }
}
