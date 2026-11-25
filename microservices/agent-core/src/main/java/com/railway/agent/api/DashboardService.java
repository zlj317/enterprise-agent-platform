package com.railway.agent.api;

import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 微服务版仪表盘聚合服务。
 *
 * <p>Agent 本地统计走 Repository，其他领域指标只通过签名内部 API 获取，避免跨服务直接查表。</p>
 */
@Service
public class DashboardService {
    /** Agent 本地统计数据访问。 */
    private final DashboardRepository repository;
    /** 仪表盘访问授权。 */
    private final PermissionService permissions;
    /** 签名内部服务客户端。 */
    private final SignedInternalClient internal;

    /** 注入本地仓库和跨服务客户端。 */
    public DashboardService(DashboardRepository repository, PermissionService permissions, SignedInternalClient internal) {
        this.repository = repository;
        this.permissions = permissions;
        this.internal = internal;
    }

    /** 汇总当前租户的应用、运行、用量、配额和告警数据。 */
    public Map<String, Object> dashboard(AuthUser user) {
        permissions.require(user, "dashboard:view");
        long tenantId = user.tenantId();
        long apps = repository.publishedApps(tenantId);
        long sessions = repository.sessions(tenantId);
        long runs = repository.runs(tenantId);
        long success = repository.successfulRuns(tenantId);
        Map<String, Object> identity = internal.getMap("iam-service", "/internal/auth/metrics?tenantId=" + tenantId);
        Map<String, Object> risk = internal.getMap("audit-security", "/internal/metrics?tenantId=" + tenantId);
        Map<String, Object> tasks = internal.getMap("rag-service", "/internal/metrics?tenantId=" + tenantId);
        Map<String, Object> usage = internal.getMap("resource-quota", "/internal/quota/usage?days=30&tenantId=" + tenantId);
        Map<String, Object> quota = internal.getMap("resource-quota", "/internal/quota/snapshot?tenantId=" + tenantId);

        long tokens = 0;
        double cost = 0;
        Map<Long, Long> appTokens = new HashMap<>();
        for (Map<String, Object> model : list(usage.get("byModel"))) {
            tokens += number(model.get("tokens"));
            cost += decimal(model.get("cost"));
        }
        for (Map<String, Object> app : list(usage.get("byApp"))) {
            appTokens.put(((Number) app.get("app_id")).longValue(), number(app.get("tokens")));
        }
        List<Map<String, Object>> ranking = repository.appRanking(tenantId).stream().map(row -> {
            Map<String, Object> item = new HashMap<>(row);
            item.put("tokens", appTokens.getOrDefault(((Number) row.get("app_id")).longValue(), 0L));
            return item;
        }).toList();

        Map<LocalDate, Map<String, Object>> daily = new HashMap<>();
        for (Map<String, Object> point : list(usage.get("daily"))) {
            daily.put(LocalDate.parse(String.valueOf(point.get("stat_date"))), point);
        }
        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate date = LocalDate.now().minusDays(i);
            Map<String, Object> point = daily.get(date);
            trend.add(Map.of("date", date.toString(),
                    "tokens", point == null ? 0 : number(point.get("prompt_tokens")) + number(point.get("completion_tokens")),
                    "cost", point == null ? 0 : decimal(point.get("cost")),
                    "runs", point == null ? 0 : number(point.get("runs"))));
        }
        List<Map<String, Object>> alerts = List.of(
                Map.of("type", "approval", "title", "待处理审批", "metric_value",
                        String.valueOf(number(identity.get("pendingApprovals"))), "level", "normal"),
                Map.of("type", "risk", "title", "风控命中", "metric_value",
                        String.valueOf(number(risk.get("riskHits"))), "level", "warning"),
                Map.of("type", "task", "title", "运行中长任务", "metric_value",
                        String.valueOf(number(tasks.get("runningTasks"))), "level", "info"));
        return Map.of(
                "stats", Map.of("publishedApps", apps, "sessions", sessions, "runs", runs,
                        "successRate", runs == 0 ? 100.0 : Math.round(success * 10000.0 / runs) / 100.0,
                        "tokens", tokens, "cost", cost, "activeUsers", number(identity.get("activeUsers")),
                        "pendingApprovals", number(identity.get("pendingApprovals")), "riskHits", number(risk.get("riskHits"))),
                "trend", trend, "ranking", ranking, "alerts", alerts, "quota", quota,
                "systemHealth", Map.of("api", "UP", "database", "UP", "modelGateway", "UP", "mcpHub", "UP", "rag", "DEGRADED"));
    }

    /** 将内部响应中的列表安全转换为 Map 列表。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Object value) {
        return value instanceof List<?> rows ? (List<Map<String, Object>>) rows : List.of();
    }

    /** 将可能为空的数字值转换为长整数。 */
    private long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }

    /** 将可能为空的数字值转换为双精度小数。 */
    private double decimal(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
