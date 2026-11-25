package com.railway.agent.service;

import com.railway.agent.repository.DashboardRepository;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 仪表盘应用服务。
 *
 * <p>负责权限、日期序列和成功率等业务计算；持久化查询全部委托给
 * {@link DashboardRepository}。该方法只读，不创建数据库事务。</p>
 */
@Service
public class DashboardService {
    /** 查询租户级仪表盘数据。 */
    private final DashboardRepository repository;
    /** 在披露指标前校验仪表盘查看权限。 */
    private final PermissionService permissions;
    /** 趋势图展示天数，由 application.yml 配置。 */
    private final int trendDays;

    /**
     * 注入数据仓库、权限服务和展示配置。
     *
     * @param repository 仪表盘只读仓库
     * @param permissions 权限服务
     * @param trendDays 趋势天数，必须为正数
     */
    public DashboardService(DashboardRepository repository, PermissionService permissions,
                            @Value("${app.dashboard.trend-days}") int trendDays) {
        if (trendDays < 1) {
            throw new IllegalArgumentException("app.dashboard.trend-days must be positive");
        }
        this.repository = repository;
        this.permissions = permissions;
        this.trendDays = trendDays;
    }

    /**
     * 返回当前租户的完整仪表盘视图。
     *
     * <p>所有数据库条件都使用认证主体中的 tenantId，绝不接受客户端指定租户。</p>
     */
    public Map<String, Object> dashboard(AuthUser user) {
        permissions.require(user, "dashboard:view");
        long tenantId = user.tenantId();
        long apps = repository.publishedApps(tenantId);
        long sessions = repository.sessions(tenantId);
        long runs = repository.runs(tenantId);
        long successfulRuns = repository.successfulRuns(tenantId);
        long tokens = repository.tokens(tenantId);
        double cost = repository.cost(tenantId);
        long activeUsers = repository.activeUsers(tenantId);
        long pendingApprovals = repository.pendingApprovals(tenantId);
        long riskHits = repository.riskHits(tenantId);

        // 生成连续日期序列；数据库没有用量的日期补零，保证前端折线图不跳点。
        List<Map<String, Object>> trend = new ArrayList<>();
        for (int offset = trendDays - 1; offset >= 0; offset--) {
            LocalDate date = LocalDate.now().minusDays(offset);
            Map<String, Object> point = repository.dailyUsage(tenantId, date);
            trend.add(Map.of(
                    "date", date.toString(),
                    "tokens", ((Number) point.get("tokens")).longValue(),
                    "cost", ((Number) point.get("cost")).doubleValue(),
                    "runs", ((Number) point.get("runs")).longValue()
            ));
        }

        Map<String, Object> stats = Map.of(
                "publishedApps", apps,
                "sessions", sessions,
                "runs", runs,
                // 没有运行记录时按 100% 展示，避免 0/0 产生 NaN。
                "successRate", runs == 0 ? 100.0 : Math.round(successfulRuns * 10000.0 / runs) / 100.0,
                "tokens", tokens,
                "cost", cost,
                "activeUsers", activeUsers,
                "pendingApprovals", pendingApprovals,
                "riskHits", riskHits
        );

        return Map.of(
                "stats", stats,
                "trend", trend,
                "ranking", repository.appRanking(tenantId),
                "alerts", repository.alerts(tenantId),
                "quota", repository.tenantQuota(tenantId),
                // 当前为静态基线状态；生产部署应由 Actuator 或 SkyWalking 探针替换。
                "systemHealth", Map.of(
                        "api", "UP", "database", "UP", "modelGateway", "UP",
                        "mcpHub", "UP", "rag", "DEGRADED"
                )
        );
    }
}
