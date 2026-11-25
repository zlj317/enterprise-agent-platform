package com.railway.agent.service;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.SnowflakeId;
import com.railway.agent.dto.AgentRequests.FeedbackRequest;
import com.railway.agent.dto.AgentRequests.PublishRequest;
import com.railway.agent.dto.AgentRequests.SessionRequest;
import com.railway.agent.repository.AgentRepository;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * Agent 会话和应用版本命令服务。
 *
 * <p>统一处理幂等、权限、归属校验、事务、快照序列化和审计；SQL 仅存在于
 * {@link AgentRepository}。服务返回业务模型，HTTP 响应由 Controller 封装。</p>
 */
@ConditionalOnProperty(prefix = "app.features", name = "agent", havingValue = "true")
@Service
public class AgentCommandService {
    /** Agent 主运行时，复用会话创建、删除和查询能力。 */
    private final AgentRuntimeOperations runtime;
    /** Agent 命令持久化。 */
    private final AgentRepository repository;
    /** 发布和回滚权限校验。 */
    private final PermissionService permissions;
    /** 发布、回滚审计。 */
    private final AuditService audit;
    /** 写操作重放保护。 */
    private final IdempotencyService idempotency;
    /** 快照 JSON 序列化与反序列化。 */
    private final ObjectMapper objectMapper;

    /** 注入命令协作者。 */
    public AgentCommandService(AgentRuntimeOperations runtime, AgentRepository repository, PermissionService permissions,
                               AuditService audit, IdempotencyService idempotency, ObjectMapper objectMapper) {
        this.runtime = runtime;
        this.repository = repository;
        this.permissions = permissions;
        this.audit = audit;
        this.idempotency = idempotency;
        this.objectMapper = objectMapper;
    }

    /** 幂等创建会话并返回数据库中的完整记录。 */
    public Map<String, Object> createSession(AuthUser user, SessionRequest request, String key) {
        requireKey(key);
        long id = idempotency.execute(user.userId() + ":agent:session:" + key,
                () -> runtime.createSession(user, request.appId(), request.title()));
        Map<String, Object> session = repository.session(id, user.tenantId());
        if (session == null) {
            throw ApiException.notFound("Session not found");
        }
        return session;
    }

    /** 幂等软删除当前用户会话。 */
    public void deleteSession(AuthUser user, long sessionId, String key) {
        requireKey(key);
        idempotency.execute(user.userId() + ":agent:session:delete:" + sessionId + ":" + key, () -> {
            runtime.deleteSession(user, sessionId);
            return null;
        });
    }

    /** 仅允许当前用户更新自己会话中的消息反馈。 */
    public void feedback(AuthUser user, long messageId, FeedbackRequest request, String key) {
        requireKey(key);
        idempotency.execute(user.userId() + ":agent:feedback:" + messageId + ":" + key, () -> {
            int updated = repository.updateFeedback(messageId, user.tenantId(), user.userId(), request.feedback());
            if (updated == 0) {
                // 不泄露消息是否存在于其他租户或属于其他用户。
                throw ApiException.notFound("Message not found");
            }
            return null;
        });
    }

    /** 在同一事务内写入快照、推进发布指针并记录审计。 */
    @Transactional
    public Map<String, Object> publish(AuthUser user, long appId, PublishRequest request, String key) {
        permissions.require(user, "agent:app:publish");
        requireKey(key);
        return idempotency.execute(user.userId() + ":agent:publish:" + appId + ":" + key, () -> {
            Map<String, Object> app = requireApp(appId, user.tenantId());
            int version = ((Number) app.getOrDefault("published_version", 0)).intValue() + 1;
            repository.insertVersion(SnowflakeId.next(), user.tenantId(), appId, version,
                    write(app), request.changeNote(), user.userId());
            repository.markPublished(appId, user.tenantId(), version);
            audit.record(user, "APP_PUBLISH", "APP", String.valueOf(appId), Map.of("version", version));
            return requireApp(appId, user.tenantId());
        });
    }

    /** 在同一事务内恢复白名单业务配置并记录回滚审计。 */
    @Transactional
    public Map<String, Object> rollback(AuthUser user, long appId, long versionId, String key) {
        permissions.require(user, "agent:app:publish");
        requireKey(key);
        return idempotency.execute(user.userId() + ":agent:rollback:" + appId + ":" + versionId + ":" + key, () -> {
            Map<String, Object> version = repository.version(versionId, appId, user.tenantId());
            if (version == null) {
                throw ApiException.notFound("Application version not found");
            }
            Map<String, Object> snapshot = repository.snakeCase(read(String.valueOf(version.get("snapshot"))));
            repository.restore(appId, user.tenantId(), snapshot);
            audit.record(user, "APP_ROLLBACK", "APP", String.valueOf(appId), Map.of("versionId", versionId));
            return requireApp(appId, user.tenantId());
        });
    }

    /** 查询应用，跨租户与不存在统一返回 404。 */
    private Map<String, Object> requireApp(long appId, long tenantId) {
        Map<String, Object> app = repository.app(appId, tenantId);
        if (app == null) {
            throw ApiException.notFound("Agent application not found");
        }
        return app;
    }

    /** 序列化可信应用快照。 */
    private String write(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize application snapshot", ex);
        }
    }

    /** 反序列化已存快照；损坏数据转换为受控 500。 */
    private Map<String, Object> read(String value) {
        try {
            return objectMapper.readValue(value, Map.class);
        } catch (Exception ex) {
            throw new ApiException(500, "Stored application snapshot is invalid");
        }
    }

    /** 所有命令写操作都必须携带幂等键。 */
    private void requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("Idempotency-Key header is required");
        }
    }
}
