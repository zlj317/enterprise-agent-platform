package com.railway.agent.micro.mcp;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.ToolService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MCP 工具调用、服务健康检查和发现的公共及内部接口。 */
@RestController
public class McpController {
    /** MCP 领域应用服务；控制器不再持有 JDBC 或业务协作者。 */
    private final McpService service;

    /** 注入应用服务，保持 HTTP 层可独立测试。 */
    public McpController(McpService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/governance/tools/invoke")
    public ApiResponse<Map<String, Object>> invoke(@AuthenticationPrincipal AuthUser user,
            @RequestBody InvokeRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.invoke(user, request.code(), request.arguments(), key));
    }

    @PostMapping("/internal/tools/invoke")
    public ApiResponse<ToolService.ToolResult> invokeInternal(@AuthenticationPrincipal AuthUser user,
            @RequestBody InternalInvokeRequest request) {
        return ApiResponse.ok(service.invokeInternal(user, request.code(), request.arguments(),
                request.runId(), request.appId()));
    }

    @PostMapping("/internal/tools/resolve")
    public ApiResponse<List<Map<String, Object>>> resolve(@AuthenticationPrincipal AuthUser user,
            @RequestBody ResolveToolsRequest request) {
        return ApiResponse.ok(service.resolve(user, request.tenantId(), request.toolIds()));
    }

    @PostMapping("/internal/tools/run-tools")
    public ApiResponse<List<String>> runTools(@AuthenticationPrincipal AuthUser user,
            @RequestBody RunToolsRequest request) {
        return ApiResponse.ok(service.runTools(user, request.tenantId(), request.runId()));
    }

    @PostMapping("/api/v1/governance/mcp/servers/{serverId}/health")
    public ApiResponse<Map<String, Object>> health(@AuthenticationPrincipal AuthUser user, @PathVariable long serverId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.health(user, serverId, key));
    }

    @PostMapping("/api/v1/governance/mcp/servers/{serverId}/discover")
    public ApiResponse<List<Map<String, Object>>> discover(@AuthenticationPrincipal AuthUser user, @PathVariable long serverId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.discover(user, serverId, key));
    }

    public record InvokeRequest(String code, Map<String, Object> arguments) {}
    public record InternalInvokeRequest(String code, Map<String, Object> arguments, Long runId, Long appId) {}
    public record ResolveToolsRequest(long tenantId, List<Long> toolIds) {}
    public record RunToolsRequest(long tenantId, long runId) {}

    @Component
    public static class McpResourceRegistry implements ResourceRegistry {
        @Override public String serviceName() { return "mcp-bus"; }
        @Override public Map<String, ResourceSpec> resources() {
            Map<String, ResourceSpec> specs = new LinkedHashMap<>();
            specs.put("mcp-servers", new ResourceSpec("agt_mcp_server", "server_id", "tool:manage", "tool:manage"));
            specs.put("tools", new ResourceSpec("agt_tool", "tool_id", "tool:manage", "tool:manage"));
            specs.put("tool-logs", new ResourceSpec("agt_tool_invoke_log", "log_id", "monitor:run:view", "monitor:run:view"));
            return specs;
        }
    }
}
