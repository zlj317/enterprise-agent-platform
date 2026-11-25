package com.railway.agent.security;

import com.railway.agent.common.AuditRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * 单体版审计服务。
 *
 * <p>只负责把业务明细脱敏后序列化，并通过共享 {@link AuditRepository} 写入本地哈希链。
 * 微服务使用同一接口，但由远程 outbox 适配器替换存储位置。</p>
 */
@Service
public class LocalAuditService implements AuditService {
    /** 共享审计持久化能力。 */
    private final AuditRepository repository;
    /** 使用平台统一 Jackson 配置序列化明细。 */
    private final ObjectMapper objectMapper;

    /** 注入审计仓库和 JSON 映射器。 */
    public LocalAuditService(AuditRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** 记录已认证用户操作。 */
    @Override
    public void record(AuthUser user, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        repository.append(user.tenantId(), user.userId(), action, resourceType, resourceId, write(detail), "web");
    }

    /** 记录后台或系统操作，用户 ID 固定为 0。 */
    @Override
    public void recordSystem(long tenantId, String action, String resourceType, String resourceId, Map<String, Object> detail) {
        repository.append(tenantId, 0L, action, resourceType, resourceId, write(detail), "system");
    }

    /** 校验当前租户审计链完整性。 */
    @Override
    public Map<String, Object> verify(long tenantId) {
        return repository.verify(tenantId);
    }

    /** 空明细统一写成空对象；序列化失败属于服务端故障。 */
    private String write(Map<String, Object> detail) {
        try {
            return objectMapper.writeValueAsString(detail == null ? Map.of() : detail);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize audit detail", ex);
        }
    }
}
