package com.railway.agent.micro.quota;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.ConsumedEventRepository;
import com.railway.agent.common.IdempotencyKeys;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.QpsLimiter;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 配额、用量、账单和运维治理的应用服务。
 *
 * <p>权限、幂等、租户边界、事务和跨服务编排集中在本类；SQL 与外部 HTTP 分别由
 * {@link QuotaRepository} 与 {@link WebhookClient} 承担。</p>
 */
@Service
public class QuotaService {
    /** 配额事件消费者名称。 */
    private static final String CONSUMER = "resource-quota";
    /** 配额数据访问。 */
    private final QuotaRepository repository;
    /** 公共接口动作授权。 */
    private final PermissionService permissions;
    /** 操作审计。 */
    private final AuditService audit;
    /** 签名内部服务客户端。 */
    private final SignedInternalClient internal;
    /** 写操作重放保护。 */
    private final IdempotencyService idempotency;
    /** 共享事件去重仓库。 */
    private final ConsumedEventRepository consumedEvents;
    /** Webhook 测试客户端。 */
    private final WebhookClient webhookClient;
    /** 进程内 QPS 预检。 */
    private final QpsLimiter qpsLimiter;
    /** 缺少显式配额时的月度 Token 上限。 */
    private final long defaultMonthlyTokenLimit;
    /** 缺少显式配额时的并发运行上限。 */
    private final long defaultConcurrentRunLimit;
    /** 缺少显式配额时的每秒请求上限。 */
    private final int defaultQpsLimit;
    /** 超出 Token 配额时的默认策略。 */
    private final String defaultExceedPolicy;
    /** 用量查询允许的最大天数。 */
    private final int maxUsageDays;

    /** 注入领域协作者、共享基础设施和业务配置。 */
    public QuotaService(QuotaRepository repository, PermissionService permissions, AuditService audit,
                        SignedInternalClient internal, IdempotencyService idempotency,
                        ConsumedEventRepository consumedEvents, WebhookClient webhookClient, QpsLimiter qpsLimiter,
                        @Value("${app.quota.default-monthly-token-limit:9223372036854775807}") long defaultMonthlyTokenLimit,
                        @Value("${app.quota.default-concurrent-run-limit:200}") long defaultConcurrentRunLimit,
                        @Value("${app.quota.default-qps-limit:100}") int defaultQpsLimit,
                        @Value("${app.quota.default-exceed-policy:BLOCK}") String defaultExceedPolicy,
                        @Value("${app.quota.max-usage-days:90}") int maxUsageDays) {
        this.repository = repository;
        this.permissions = permissions;
        this.audit = audit;
        this.internal = internal;
        this.idempotency = idempotency;
        this.consumedEvents = consumedEvents;
        this.webhookClient = webhookClient;
        this.qpsLimiter = qpsLimiter;
        this.defaultMonthlyTokenLimit = Math.max(defaultMonthlyTokenLimit, 1);
        this.defaultConcurrentRunLimit = Math.max(defaultConcurrentRunLimit, 1);
        this.defaultQpsLimit = Math.max(defaultQpsLimit, 1);
        this.defaultExceedPolicy = defaultExceedPolicy;
        this.maxUsageDays = Math.max(maxUsageDays, 1);
    }

    /** 返回当前租户配额、活动运行数和策略列表。 */
    public Map<String, Object> quota(AuthUser user) {
        permissions.require(user, "usage:view");
        return snapshot(user);
    }

    /** 返回当前租户指定天数范围内的用量统计。 */
    public Map<String, Object> usage(AuthUser user, int days) {
        permissions.require(user, "usage:view");
        return usage(user.tenantId(), days);
    }

    /** 幂等生成月度账单，账单明细写入处于同一事务。 */
    @Transactional
    public Map<String, Object> generateBills(AuthUser user, String month, String key) {
        permissions.require(user, "budget:manage");
        String safeMonth = month == null || month.isBlank() ? LocalDate.now().toString().substring(0, 7) : month;
        return idempotent(user, "bill:generate:" + safeMonth, key, () -> {
            List<Map<String, Object>> groups = repository.billGroups(user.tenantId(), safeMonth);
            LocalDateTime now = LocalDateTime.now();
            for (Map<String, Object> group : groups) {
                repository.insertBill(user.tenantId(), user.userId(), safeMonth, group, now);
            }
            audit.record(user, "BILL_GENERATE", "BILLING", safeMonth, Map.of("groups", groups.size()));
            return Map.of("month", safeMonth, "generated", groups.size());
        });
    }

    /** 执行启用的生命周期策略，并通过签名 API 清理对应领域数据。 */
    public Map<String, Object> runLifecycle(AuthUser user, String key) {
        permissions.require(user, "lifecycle:manage");
        return idempotent(user, "lifecycle:run", key, () -> {
            List<Map<String, Object>> policies = repository.activeLifecyclePolicies(user.tenantId());
            int affected = 0;
            for (Map<String, Object> policy : policies) {
                String type = String.valueOf(policy.get("resource_type"));
                String service = switch (type) {
                    case "SESSION", "STEP", "MEMORY", "MESSAGE", "RUN" -> "agent-core";
                    case "DOCUMENT" -> "rag-service";
                    default -> null;
                };
                if (service == null) {
                    continue;
                }
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime before = now.minusDays(((Number) policy.get("retention_days")).longValue());
                Map<String, Object> purgeResult = internal.postMap(service, "/internal/lifecycle/purge",
                        Map.of("tenantId", user.tenantId(), "resourceType", type, "before", before.toString()));
                int count = ((Number) purgeResult.getOrDefault("affected", 0)).intValue();
                repository.updateLifecyclePolicy(policy.get("policy_id"), count, now, now.plusDays(1));
                repository.insertArchiveLog(user.tenantId(), user.userId(), type, policy.get("policy_id"),
                        "Retention policy execution", now);
                affected += count;
            }
            audit.record(user, "LIFECYCLE_RUN", "LIFECYCLE", "all", Map.of("affected", affected));
            return Map.of("affected", affected, "policies", policies.size());
        });
    }

    /** 幂等执行灾备演练并更新计划状态。 */
    @Transactional
    public Map<String, Object> drill(AuthUser user, long planId, String key) {
        permissions.require(user, "dr:manage");
        return idempotent(user, "dr:drill:" + planId, key, () -> {
            if (repository.findDrPlan(planId, user.tenantId()) == null) {
                throw ApiException.notFound("Disaster recovery plan not found");
            }
            LocalDateTime now = LocalDateTime.now();
            repository.markDrReady(planId, now);
            audit.record(user, "DR_DRILL", "DR_PLAN", String.valueOf(planId),
                    Map.of("result", "PASSED", "mode", "SIMULATION"));
            return repository.findDrPlan(planId, user.tenantId());
        });
    }

    /** 幂等测试 Webhook，并持久化成功或失败次数。 */
    public Map<String, Object> testWebhook(AuthUser user, long webhookId, String key) {
        permissions.require(user, "integration:manage");
        return idempotent(user, "webhook:test:" + webhookId, key, () -> {
            Map<String, Object> webhook = repository.findWebhook(webhookId, user.tenantId());
            if (webhook == null) {
                throw ApiException.notFound("Webhook not found");
            }
            WebhookClient.Delivery delivery = webhookClient.deliver(webhook, user.tenantId());
            LocalDateTime now = LocalDateTime.now();
            repository.recordWebhookResult(webhookId, delivery.success(), now);
            audit.record(user, "WEBHOOK_TEST", "WEBHOOK", String.valueOf(webhookId),
                    Map.of("success", delivery.success(), "status", delivery.status()));
            return Map.of("success", delivery.success(), "status", delivery.status(), "webhookId", webhookId);
        });
    }

    /** 内部配额预检：Token、并发和 QPS 任一超限均返回统一 429。 */
    public void check(AuthUser user, long tenantId, int estimatedTokens) {
        TenantGuard.requireSameTenant(user, tenantId, "Quota");
        if (estimatedTokens < 0) {
            throw ApiException.badRequest("estimatedTokens cannot be negative");
        }
        Map<String, Object> quota = repository.quotaRow(user.tenantId());
        long used = number(quota.getOrDefault("used_tokens", 0));
        long limit = number(quota.getOrDefault("monthly_token_limit", defaultMonthlyTokenLimit));
        String policy = String.valueOf(quota.getOrDefault("exceed_policy", defaultExceedPolicy));
        if ("BLOCK".equals(policy) && estimatedTokens > limit - used) {
            throw ApiException.tooMany("Monthly token quota exceeded");
        }
        Map<String, Object> running = internal.getMap("agent-core",
                "/internal/runs/active-count?tenantId=" + user.tenantId());
        long concurrentLimit = number(quota.getOrDefault("concurrent_run_limit", defaultConcurrentRunLimit));
        if (number(running.getOrDefault("count", 0)) >= concurrentLimit) {
            throw ApiException.tooMany("Tenant concurrency limit reached");
        }
        int qpsLimit = (int) number(quota.getOrDefault("qps_limit", defaultQpsLimit));
        if (!qpsLimiter.tryAcquire(user.tenantId(), user.userId(), qpsLimit)) {
            throw ApiException.tooMany("QPS limit exceeded");
        }
    }

    /** 幂等消费 Token 用量，业务写入与事件标记位于同一事务。 */
    @Transactional
    public void consume(AuthUser user, long eventId, long tenantId, long userId, long appId, long runId,
                        String modelCode, int promptTokens, int completionTokens, double cost) {
        TenantGuard.requireSameTenant(user, tenantId, "Quota");
        if (promptTokens < 0 || completionTokens < 0 || cost < 0) {
            throw ApiException.badRequest("Token usage and cost cannot be negative");
        }
        if (consumedEvents.isConsumed(CONSUMER, eventId)) {
            return;
        }
        int tokens;
        try {
            tokens = Math.addExact(promptTokens, completionTokens);
        } catch (ArithmeticException ex) {
            throw ApiException.badRequest("Token usage exceeds the supported range");
        }
        LocalDateTime now = LocalDateTime.now();
        repository.addUsedTokens(tenantId, tokens);
        repository.insertTokenUsage(tenantId, userId, appId, runId, modelCode,
                promptTokens, completionTokens, cost, now);
        consumedEvents.markConsumed(CONSUMER, tenantId, eventId);
    }

    /** 内部用量查询，租户必须与签名身份一致。 */
    public Map<String, Object> internalUsage(AuthUser user, long tenantId, int days) {
        TenantGuard.requireSameTenant(user, tenantId, "Quota");
        return usage(tenantId, days);
    }

    /** 内部配额快照，租户必须与签名身份一致。 */
    public Map<String, Object> internalSnapshot(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Quota");
        return snapshot(user);
    }

    /** 返回灾备计划和启用生命周期策略数量。 */
    public Map<String, Object> governanceSummary(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Quota");
        return Map.of("disasterRecovery", repository.drPlans(tenantId),
                "activeLifecyclePolicies", repository.activeLifecycleCount(tenantId));
    }

    /** 记录其他服务提交的导出水印；单条写入保留明确事务边界。 */
    @Transactional
    public void recordExport(AuthUser user, long tenantId, long userId, String resourceType,
                             String watermark, String fileName) {
        TenantGuard.requireSameTenant(user, tenantId, "Export");
        repository.insertExportLog(tenantId, userId, resourceType, watermark, fileName, LocalDateTime.now());
    }

    /** 组合本地配额和 Agent 活动运行数。 */
    private Map<String, Object> snapshot(AuthUser user) {
        Map<String, Object> tenant = repository.quotaRow(user.tenantId());
        Map<String, Object> running = internal.getMap("agent-core",
                "/internal/runs/active-count?tenantId=" + user.tenantId());
        tenant.put("runningRuns", running.getOrDefault("count", 0));
        tenant.put("policies", repository.quotaPolicies(user.tenantId()));
        return tenant;
    }

    /** 汇总日、模型和应用维度用量，并限制查询时间范围。 */
    private Map<String, Object> usage(long tenantId, int days) {
        int safeDays = Math.max(1, Math.min(days, maxUsageDays));
        String since = LocalDate.now().minusDays(safeDays - 1).toString();
        return Map.of("daily", repository.dailyUsage(tenantId, since),
                "byModel", repository.usageByModel(tenantId),
                "byApp", repository.usageByApp(tenantId),
                "quota", repository.quotaRow(tenantId));
    }

    /** 统一校验幂等键并执行业务动作。 */
    private <T> T idempotent(AuthUser user, String operation, String key, Supplier<T> action) {
        String safeKey = IdempotencyKeys.require(key);
        return idempotency.execute(user.userId() + ":" + operation + ":" + safeKey, action::get);
    }

    /** 将数据库或内部响应中的数字值安全转换为长整数。 */
    private long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }
}
