package com.railway.agent.micro.quota;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额、用量、账单和运维治理的 HTTP 适配层。
 *
 * <p>控制器仅负责路由、参数绑定和统一响应封装；权限、幂等、事务、SQL 与跨服务调用
 * 均由 {@link QuotaService} 及其协作者处理，避免业务规则散落在传输层。</p>
 */
@RestController
public class QuotaController {
    /** 配额领域应用服务。 */
    private final QuotaService service;

    /** 注入配额应用服务。 */
    public QuotaController(QuotaService service) {
        this.service = service;
    }

    /** 返回当前租户配额、活动运行数和策略列表。 */
    @GetMapping("/api/v1/governance/quota")
    public ApiResponse<Map<String, Object>> quota(@AuthenticationPrincipal AuthUser user) {
        return ApiResponse.ok(service.quota(user));
    }

    /** 返回当前租户指定天数范围内的用量统计。 */
    @GetMapping("/api/v1/governance/usage")
    public ApiResponse<Map<String, Object>> usage(@AuthenticationPrincipal AuthUser user,
            @RequestParam(defaultValue = "30") int days) {
        return ApiResponse.ok(service.usage(user, days));
    }

    /** 幂等生成月度账单。 */
    @PostMapping("/api/v1/governance/bills/generate")
    public ApiResponse<Map<String, Object>> bills(@AuthenticationPrincipal AuthUser user, @RequestBody BillRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.generateBills(user, request.month(), key));
    }

    /** 执行启用的生命周期策略。 */
    @PostMapping("/api/v1/governance/lifecycle/run")
    public ApiResponse<Map<String, Object>> lifecycle(@AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.runLifecycle(user, key));
    }

    /** 幂等执行灾备演练。 */
    @PostMapping("/api/v1/governance/dr/{planId}/drill")
    public ApiResponse<Map<String, Object>> drill(@AuthenticationPrincipal AuthUser user, @PathVariable long planId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.drill(user, planId, key));
    }

    /** 幂等测试 Webhook 投递。 */
    @PostMapping("/api/v1/governance/webhooks/{webhookId}/test")
    public ApiResponse<Map<String, Object>> webhook(@AuthenticationPrincipal AuthUser user, @PathVariable long webhookId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(service.testWebhook(user, webhookId, key));
    }

    /** 内部配额预检；业务规则与租户校验由服务层执行。 */
    @PostMapping("/internal/quota/check")
    public ApiResponse<Void> check(@AuthenticationPrincipal AuthUser user, @RequestBody CheckRequest request) {
        service.check(user, request.tenantId(), request.estimatedTokens());
        return ApiResponse.ok(null);
    }

    /** 内部幂等 Token 用量消费入口。 */
    @PostMapping("/internal/quota/consume")
    public ApiResponse<Void> consume(@AuthenticationPrincipal AuthUser user, @RequestBody ConsumeRequest request) {
        service.consume(user, request.eventId(), request.tenantId(), request.userId(), request.appId(),
                request.runId(), request.modelCode(), request.promptTokens(), request.completionTokens(), request.cost());
        return ApiResponse.ok(null);
    }

    /** 内部用量查询入口。 */
    @GetMapping("/internal/quota/usage")
    public ApiResponse<Map<String, Object>> internalUsage(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId, @RequestParam(defaultValue = "30") int days) {
        return ApiResponse.ok(service.internalUsage(user, tenantId, days));
    }

    /** 内部配额快照查询入口。 */
    @GetMapping("/internal/quota/snapshot")
    public ApiResponse<Map<String, Object>> internalSnapshot(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId) {
        return ApiResponse.ok(service.internalSnapshot(user, tenantId));
    }

    /** 内部治理摘要查询入口。 */
    @GetMapping("/internal/governance/summary")
    public ApiResponse<Map<String, Object>> governanceSummary(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId) {
        return ApiResponse.ok(service.governanceSummary(user, tenantId));
    }

    /** 内部导出水印记录入口。 */
    @PostMapping("/internal/exports")
    public ApiResponse<Void> recordExport(@AuthenticationPrincipal AuthUser user, @RequestBody ExportRequest request) {
        service.recordExport(user, request.tenantId(), request.userId(), request.resourceType(),
                request.watermark(), request.fileName());
        return ApiResponse.ok(null);
    }

    /** 月度账单生成参数。 */
    public record BillRequest(String month) {}

    /** 配额预检参数；租户用于防止跨租户调用。 */
    public record CheckRequest(long tenantId, int estimatedTokens) {}

    /** Token 消费事件；eventId 是事务内去重键。 */
    public record ConsumeRequest(long eventId, long tenantId, long userId, long appId, long runId,
                                 String modelCode, int promptTokens, int completionTokens, double cost) {}

    /** 数据导出水印参数。 */
    public record ExportRequest(long tenantId, long userId, String resourceType, String watermark, String fileName) {}

    /** 向共享资源网关注册本服务拥有的数据表及权限边界。 */
    @Component
    public static class QuotaResourceRegistry implements ResourceRegistry {
        /** 返回微服务发现名称。 */
        @Override
        public String serviceName() {
            return "resource-quota";
        }

        /** 表名和主键均为服务端白名单，不接受客户端任意 SQL 标识符。 */
        @Override
        public Map<String, ResourceSpec> resources() {
            Map<String, ResourceSpec> specs = new LinkedHashMap<>();
            specs.put("quotas", new ResourceSpec("sys_tenant_quota", "quota_id", "usage:view", "quota:manage"));
            specs.put("token-usage", new ResourceSpec("agt_token_usage", "usage_id", "usage:view", "usage:view"));
            specs.put("bills", new ResourceSpec("sys_bill", "bill_id", "usage:bill:view", "budget:manage"));
            specs.put("export-logs", new ResourceSpec("sys_export_log", "log_id", "audit:log:query", "export:data"));
            specs.put("changes", new ResourceSpec("sys_change_record", "change_id", "change:manage", "change:manage"));
            specs.put("webhooks", new ResourceSpec("sys_webhook", "webhook_id", "integration:manage", "integration:manage"));
            specs.put("lifecycle-policies", new ResourceSpec("sys_lifecycle_policy", "policy_id", "lifecycle:manage", "lifecycle:manage"));
            specs.put("dr-plans", new ResourceSpec("sys_dr_plan", "plan_id", "dr:manage", "dr:manage"));
            specs.put("archive-logs", new ResourceSpec("kb_archive_log", "archive_id", "lifecycle:manage", "lifecycle:manage"));
            return specs;
        }
    }
}
