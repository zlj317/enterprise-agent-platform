package com.railway.agent.micro.agent;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 配额、审计和生命周期服务使用的签名内部接口。 */
@RestController
public class InternalAgentController {
    /** Agent 内部应用服务。 */
    private final InternalAgentService service;

    /** 注入应用服务。 */
    public InternalAgentController(InternalAgentService service) {
        this.service = service;
    }

    @GetMapping("/internal/runs/active-count")
    public ApiResponse<Map<String, Object>> activeRuns(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId) {
        return ApiResponse.ok(service.activeRuns(user, tenantId));
    }

    @GetMapping("/internal/evaluations/summary")
    public ApiResponse<Map<String, Object>> evaluationSummary(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId) {
        return ApiResponse.ok(service.evaluationSummary(user, tenantId));
    }

    @PostMapping("/internal/lifecycle/purge")
    public ApiResponse<Map<String, Object>> purge(@AuthenticationPrincipal AuthUser user,
            @RequestBody PurgeRequest request) {
        return ApiResponse.ok(service.purge(user, request.tenantId(), request.resourceType(), request.before()));
    }

    public record PurgeRequest(long tenantId, String resourceType, String before) {}
}
