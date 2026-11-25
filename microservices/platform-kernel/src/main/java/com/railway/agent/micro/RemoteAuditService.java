package com.railway.agent.micro;

import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 非审计服务通过 outbox 发布审计事件，调度器可靠投递，避免跨边界直接访问审计表。 */
@Component
@ConditionalOnProperty(name = "app.audit.remote-enabled", havingValue = "true")
public class RemoteAuditService implements AuditService {
    private final SignedInternalClient client;
    private final OutboxService outbox;

    public RemoteAuditService(SignedInternalClient client, OutboxService outbox) {
        this.client = client;
        this.outbox = outbox;
    }

    @Override
    public void record(AuthUser user, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        outbox.append("AUDIT_RECORD", user.tenantId(), user.userId(), 0, Map.of(
                "tenantId", user.tenantId(), "userId", user.userId(), "action", action,
                "resourceType", resourceType, "resourceId", resourceId, "detail", detail == null ? Map.of() : detail,
                "source", user.userId() == 0 ? "system" : "web"));
    }

    @Override
    public void recordSystem(long tenantId, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        outbox.append("AUDIT_RECORD", tenantId, 0, 0, Map.of(
                "tenantId", tenantId, "userId", 0, "action", action,
                "resourceType", resourceType, "resourceId", resourceId, "detail", detail == null ? Map.of() : detail,
                "source", "system"));
    }

    @Override
    public Map<String, Object> verify(long tenantId) {
        return client.get("audit-security", "/internal/audit/verify?tenantId=" + tenantId, Map.class);
    }
}
