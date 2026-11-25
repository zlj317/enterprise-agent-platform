package com.railway.agent.security;

import com.railway.agent.common.AuditRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * audit-security 的本地审计实现。
 *
 * <p>与单体版共用审计仓库和哈希算法；额外提供 recordEvent，以保留内部事件中的原始
 * 操作人和来源。{@code @Primary} 确保启用远程适配器时仍由本服务完成实际落库。</p>
 */
@Service
@Primary
public class LocalAuditService implements AuditService {
    /** 平台共享审计仓库。 */
    private final AuditRepository repository;
    /** 平台统一 JSON 映射器。 */
    private final ObjectMapper objectMapper;

    /** 注入共享仓库和序列化器。 */
    public LocalAuditService(AuditRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** 记录已认证用户操作。 */
    @Override
    public void record(AuthUser user, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        append(user.tenantId(), user.userId(), action, resourceType, resourceId, detail, "web");
    }

    /** 记录系统操作。 */
    @Override
    public void recordSystem(long tenantId, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        append(tenantId, 0L, action, resourceType, resourceId, detail, "system");
    }

    /** 保留内部事件中的原始操作人和来源。 */
    public void recordEvent(long tenantId, long userId, String action, String resourceType,
                            String resourceId, Map<String, Object> detail, String source) {
        append(tenantId, userId, action, resourceType, resourceId, detail, source == null ? "system" : source);
    }

    /** 校验审计哈希链。 */
    @Override
    public Map<String, Object> verify(long tenantId) {
        return repository.verify(tenantId);
    }

    /** 统一序列化并追加审计事件。 */
    private void append(long tenantId, long userId, String action, String resourceType,
                        String resourceId, Map<String, Object> detail, String source) {
        String safeDetail;
        try {
            safeDetail = objectMapper.writeValueAsString(detail == null ? Map.of() : detail);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize audit detail", ex);
        }
        repository.append(tenantId, userId, action, resourceType, resourceId, safeDetail, source);
    }
}
