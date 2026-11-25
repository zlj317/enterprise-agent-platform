package com.railway.agent.micro.audit;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.PageResult;
import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import com.railway.agent.security.AuthUser;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** 审计查询、导出、完整性校验、风控测试和治理报表的公共门面。 */
@RestController
@RequestMapping("/api/v1/governance")
public class AuditController {
    /** 审计查询与报表应用服务。 */
    private final AuditQueryService service;

    /** 注入应用服务，控制器只处理 HTTP 与下载响应。 */
    public AuditController(AuditQueryService service) {
        this.service = service;
    }

    @GetMapping("/audit")
    public ApiResponse<PageResult<Map<String, Object>>> audit(@AuthenticationPrincipal AuthUser user,
            @RequestParam(required = false) String action, @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String resourceType, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.audit(user, action, userId, resourceType, page, size));
    }

    @GetMapping("/audit/verify")
    public ApiResponse<Map<String, Object>> verify(@AuthenticationPrincipal AuthUser user) {
        return ApiResponse.ok(service.verify(user));
    }

    @GetMapping("/audit/export")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthUser user) {
        AuditQueryService.AuditExport export = service.export(user);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + export.fileName() + "\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(export.content());
    }

    @PostMapping("/risk-rules/test")
    public ApiResponse<Map<String, Object>> testRisk(@AuthenticationPrincipal AuthUser user, @RequestBody RiskRequest request) {
        return ApiResponse.ok(service.testRisk(user, request.pattern(), request.action(), request.content()));
    }

    @GetMapping("/reports/overview")
    public ApiResponse<Map<String, Object>> report(@AuthenticationPrincipal AuthUser user) {
        return ApiResponse.ok(service.report(user));
    }

    /** 风控规则测试请求。 */
    public record RiskRequest(String pattern, String action, String content) {}

    /** 审计服务只注册自身拥有的安全与合规资源。 */
    @Component
    public static class AuditResourceRegistry implements ResourceRegistry {
        @Override public String serviceName() { return "audit-security"; }
        @Override public Map<String, ResourceSpec> resources() {
            Map<String, ResourceSpec> specs = new LinkedHashMap<>();
            specs.put("risk-rules", new ResourceSpec("agt_risk_rule", "rule_id", "risk:rule:manage", "risk:rule:manage"));
            specs.put("risk-hits", new ResourceSpec("agt_risk_hit", "hit_id", "risk:hit:view", "risk:rule:manage"));
            specs.put("compliance-items", new ResourceSpec("sys_compliance_item", "item_id", "compliance:view", "compliance:view"));
            return specs;
        }
    }
}
