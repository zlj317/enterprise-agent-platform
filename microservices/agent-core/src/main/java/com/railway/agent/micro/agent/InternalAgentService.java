package com.railway.agent.micro.agent;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.DateTimeParser;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Agent 内部运行指标、评测汇总和生命周期清理服务。
 *
 * <p>资源类型先转换为 Repository 白名单枚举，再生成 SQL；事务边界位于 Service。</p>
 */
@Service
public class InternalAgentService {
    /** Agent 生命周期数据访问。 */
    private final AgentLifecycleRepository repository;

    /** 注入数据访问层。 */
    public InternalAgentService(AgentLifecycleRepository repository) {
        this.repository = repository;
    }

    /** 返回当前租户的活动运行数。 */
    public Map<String, Object> activeRuns(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Agent");
        return Map.of("count", repository.activeRuns(user.tenantId()));
    }

    /** 返回当前租户的评测汇总。 */
    public Map<String, Object> evaluationSummary(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Agent");
        return repository.evaluationSummary(user.tenantId());
    }

    /** 校验资源类型并原子软删除过期记录。 */
    @Transactional
    public Map<String, Object> purge(AuthUser user, long tenantId, String resourceType, String before) {
        TenantGuard.requireSameTenant(user, tenantId, "Agent");
        AgentLifecycleRepository.ResourceType type = switch (resourceType) {
            case "SESSION" -> AgentLifecycleRepository.ResourceType.SESSION;
            case "STEP" -> AgentLifecycleRepository.ResourceType.STEP;
            case "MEMORY" -> AgentLifecycleRepository.ResourceType.MEMORY;
            case "MESSAGE" -> AgentLifecycleRepository.ResourceType.MESSAGE;
            case "RUN" -> AgentLifecycleRepository.ResourceType.RUN;
            default -> throw ApiException.badRequest("Unsupported Agent resource type");
        };
        LocalDateTime cutoff = DateTimeParser.local(before, "before");
        int affected = repository.purge(user.tenantId(), type, cutoff);
        return Map.of("affected", affected);
    }
}
