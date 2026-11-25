package com.railway.agent.micro.mcp;

import com.railway.agent.common.IdempotencyKeys;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import com.railway.agent.service.ToolService;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具调用、健康检查和服务发现的应用服务。
 *
 * <p>集中承载权限、幂等、租户边界和输出规范化；Repository 只负责 SQL，
 * Controller 只负责 HTTP 绑定与统一响应封装。</p>
 */
@Service
public class McpService {
    /** 工具执行、健康检查和发现能力。 */
    private final ToolService tools;
    /** 公共接口动作授权。 */
    private final PermissionService permissions;
    /** 写操作重放保护。 */
    private final IdempotencyService idempotency;
    /** 工具解析和运行记录查询。 */
    private final McpRepository repository;

    /** 注入领域协作者，避免 Service 反向依赖 Controller。 */
    public McpService(ToolService tools, PermissionService permissions, IdempotencyService idempotency,
                      McpRepository repository) {
        this.tools = tools;
        this.permissions = permissions;
        this.idempotency = idempotency;
        this.repository = repository;
    }

    /** 公共工具调用：校验权限和幂等键后执行，并保持既有响应结构。 */
    public Map<String, Object> invoke(AuthUser user, String code, Map<String, Object> arguments, String key) {
        permissions.require(user, "tool:manage");
        String safeKey = IdempotencyKeys.require(key);
        return idempotency.execute(user.userId() + ":tool:invoke:" + code + ":" + safeKey,
                () -> output(tools.invoke(user, code, arguments == null ? Map.of() : arguments, null, null)));
    }

    /** Agent 运行时调用工具，保留运行和应用上下文。 */
    public ToolService.ToolResult invokeInternal(AuthUser user, String code, Map<String, Object> arguments,
                                                 Long runId, Long appId) {
        return tools.invoke(user, code, arguments == null ? Map.of() : arguments, runId, appId);
    }

    /** 解析内部请求指定的工具，租户必须来自签名身份。 */
    public List<Map<String, Object>> resolve(AuthUser user, long tenantId, List<Long> toolIds) {
        TenantGuard.requireSameTenant(user, tenantId, "Tool");
        return repository.resolveTools(user.tenantId(), toolIds);
    }

    /** 查询运行中成功调用的工具编码。 */
    public List<String> runTools(AuthUser user, long tenantId, long runId) {
        TenantGuard.requireSameTenant(user, tenantId, "Tool");
        return repository.successfulToolCodes(user.tenantId(), runId);
    }

    /** 对指定 MCP 服务执行幂等健康检查。 */
    public Map<String, Object> health(AuthUser user, long serverId, String key) {
        permissions.require(user, "tool:manage");
        String safeKey = IdempotencyKeys.require(key);
        return idempotency.execute(user.userId() + ":mcp:health:" + serverId + ":" + safeKey,
                () -> tools.health(serverId, user.tenantId()));
    }

    /** 对指定 MCP 服务执行幂等工具发现。 */
    public List<Map<String, Object>> discover(AuthUser user, long serverId, String key) {
        permissions.require(user, "tool:manage");
        String safeKey = IdempotencyKeys.require(key);
        return idempotency.execute(user.userId() + ":mcp:discover:" + serverId + ":" + safeKey,
                () -> tools.discover(serverId, user.tenantId()));
    }

    /** 将工具输出规范为既有 Map 响应，非对象输出放入 output 字段。 */
    private Map<String, Object> output(ToolService.ToolResult result) {
        if (result.output() instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> output = new LinkedHashMap<>((Map<String, Object>) map);
            return output;
        }
        return Map.of("output", result.output());
    }
}
