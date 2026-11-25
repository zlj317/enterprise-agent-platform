package com.railway.agent.micro.audit;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.RiskService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Agent 运行时输入/输出风控及仪表盘指标使用的签名内部接口。 */
@RestController
public class InternalRiskController {
    /** 风控内部应用服务。 */
    private final InternalRiskService service;

    /** 注入应用服务。 */
    public InternalRiskController(InternalRiskService service) {
        this.service = service;
    }

    @PostMapping("/internal/risk/inspect")
    public ApiResponse<RiskService.Decision> inspect(@AuthenticationPrincipal AuthUser user,
            @RequestBody InspectRequest request) {
        return ApiResponse.ok(service.inspect(user, request.tenantId(), request.direction(),
                request.content(), request.runId()));
    }

    @GetMapping("/internal/metrics")
    public ApiResponse<Map<String, Object>> metrics(@AuthenticationPrincipal AuthUser user, @RequestParam long tenantId) {
        return ApiResponse.ok(service.metrics(user, tenantId));
    }

    public record InspectRequest(long tenantId, String direction, String content, Long runId) {}
}
