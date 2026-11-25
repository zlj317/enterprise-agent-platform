package com.railway.agent.micro.iam;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 保留治理审批决定的公共契约，由 IAM 拥有审批状态和身份授权副作用。 */
@RestController
@RequestMapping("/api/v1/governance/approvals")
public class ApprovalController {
    /** 审批应用服务。 */
    private final ApprovalService service;

    /** 注入应用服务，控制器不再接触数据库和事务。 */
    public ApprovalController(ApprovalService service) {
        this.service = service;
    }

    @PostMapping("/{approvalId}/decision")
    public ApiResponse<Map<String, Object>> decide(@AuthenticationPrincipal AuthUser user, @PathVariable long approvalId,
            @RequestBody DecisionRequest request, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.decide(user, approvalId, request.action(), request.comment(), key));
    }

    /** 审批决定请求。 */
    public record DecisionRequest(String action, String comment) {}
}
