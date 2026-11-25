package com.railway.agent.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 仪表盘只读聚合仓库。
 *
 * <p>控制器和业务服务不再直接编写 SQL；所有查询在这里统一绑定 tenantId，
 * 并通过 del_flag 过滤已删除数据。返回值保留数据库投影，以便维持既有 API 字段。</p>
 */
@Repository
public class DashboardRepository {
    /** 已发布应用数量。 */
    private static final String PUBLISHED_APPS =
            "SELECT COUNT(*) FROM agt_app WHERE tenant_id=? AND del_flag=0 AND status=1";
    /** 当前租户的会话数量。 */
    private static final String SESSIONS =
            "SELECT COUNT(*) FROM agt_session WHERE tenant_id=? AND del_flag=0";
    /** 当前租户的运行总数。 */
    private static final String RUNS =
            "SELECT COUNT(*) FROM agt_run WHERE tenant_id=? AND del_flag=0";
    /** 成功结束的运行数量，用于计算成功率。 */
    private static final String SUCCESSFUL_RUNS =
            "SELECT COUNT(*) FROM agt_run WHERE tenant_id=? AND del_flag=0 AND state='SUCCESS'";
    /** 输入与输出 Token 的总和。 */
    private static final String TOKENS =
            "SELECT COALESCE(SUM(prompt_tokens+completion_tokens),0) FROM agt_token_usage WHERE tenant_id=?";
    /** 模型调用成本总和。 */
    private static final String COST =
            "SELECT COALESCE(SUM(cost_amount),0) FROM agt_token_usage WHERE tenant_id=?";
    /** 启用中的用户数量。 */
    private static final String ACTIVE_USERS =
            "SELECT COUNT(*) FROM sys_user WHERE tenant_id=? AND del_flag=0 AND status=1";
    /** 待处理审批数量。 */
    private static final String PENDING_APPROVALS =
            "SELECT COUNT(*) FROM sys_approval WHERE tenant_id=? AND del_flag=0 AND state='PENDING'";
    /** 风控命中数量。 */
    private static final String RISK_HITS =
            "SELECT COUNT(*) FROM agt_risk_hit WHERE tenant_id=? AND del_flag=0";
    /** 指定自然日的 Token、成本和运行次数。 */
    private static final String DAILY_USAGE = """
            SELECT COALESCE(SUM(prompt_tokens+completion_tokens),0) tokens,
                   COALESCE(SUM(cost_amount),0) cost,
                   COUNT(*) runs
            FROM agt_token_usage WHERE tenant_id=? AND stat_date=?
            """;
    /** 应用维度的运行数与 Token 排行。 */
    private static final String APP_RANKING = """
            SELECT a.app_id, a.app_name, COUNT(r.run_id) runs,
                   COALESCE(SUM(u.prompt_tokens+u.completion_tokens),0) tokens
            FROM agt_app a
            LEFT JOIN agt_run r ON r.app_id=a.app_id AND r.del_flag=0
            LEFT JOIN agt_token_usage u ON u.app_id=a.app_id AND u.del_flag=0
            WHERE a.tenant_id=? AND a.del_flag=0
            GROUP BY a.app_id,a.app_name
            ORDER BY runs DESC
            """;
    /** 审批、风控和长任务三类告警。 */
    private static final String ALERTS = """
            SELECT 'approval' type, '待处理审批' title,
                   CAST(COUNT(*) AS VARCHAR) metric_value, 'normal' level
            FROM sys_approval WHERE tenant_id=? AND state='PENDING' AND del_flag=0
            UNION ALL
            SELECT 'risk' type, '风控命中' title,
                   CAST(COUNT(*) AS VARCHAR) metric_value, 'warning' level
            FROM agt_risk_hit WHERE tenant_id=? AND del_flag=0
            UNION ALL
            SELECT 'task' type, '运行中长任务' title,
                   CAST(COUNT(*) AS VARCHAR) metric_value, 'info' level
            FROM agt_workflow_task WHERE tenant_id=? AND state='RUNNING' AND del_flag=0
            """;
    /** 当前租户最先创建的一条租户级配额。 */
    private static final String TENANT_QUOTA = """
            SELECT monthly_token_limit,used_tokens,qps_limit,concurrent_run_limit
            FROM sys_tenant_quota
            WHERE tenant_id=? AND scope_level='TENANT' AND del_flag=0
            ORDER BY quota_id LIMIT 1
            """;

    /** 注入 Spring JDBC 模板；SQL 仅在本仓库内出现。 */
    private final JdbcTemplate jdbc;

    /** 构造仪表盘数据访问器。 */
    public DashboardRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 统计已发布应用数。 */
    public long publishedApps(long tenantId) {
        return count(PUBLISHED_APPS, tenantId);
    }

    /** 统计会话数。 */
    public long sessions(long tenantId) {
        return count(SESSIONS, tenantId);
    }

    /** 统计运行数。 */
    public long runs(long tenantId) {
        return count(RUNS, tenantId);
    }

    /** 统计成功运行数。 */
    public long successfulRuns(long tenantId) {
        return count(SUCCESSFUL_RUNS, tenantId);
    }

    /** 统计 Token 总量。 */
    public long tokens(long tenantId) {
        return count(TOKENS, tenantId);
    }

    /** 统计成本总量。 */
    public double cost(long tenantId) {
        Double value = jdbc.queryForObject(COST, Double.class, tenantId);
        return value == null ? 0D : value;
    }

    /** 统计启用用户数。 */
    public long activeUsers(long tenantId) {
        return count(ACTIVE_USERS, tenantId);
    }

    /** 统计待处理审批数。 */
    public long pendingApprovals(long tenantId) {
        return count(PENDING_APPROVALS, tenantId);
    }

    /** 统计风控命中数。 */
    public long riskHits(long tenantId) {
        return count(RISK_HITS, tenantId);
    }

    /** 查询某一天的用量；调用方负责补齐没有数据的日期。 */
    public Map<String, Object> dailyUsage(long tenantId, LocalDate date) {
        return jdbc.queryForMap(DAILY_USAGE, tenantId, date.toString());
    }

    /** 查询应用排行。 */
    public List<Map<String, Object>> appRanking(long tenantId) {
        return jdbc.queryForList(APP_RANKING, tenantId);
    }

    /** 查询治理告警。 */
    public List<Map<String, Object>> alerts(long tenantId) {
        return jdbc.queryForList(ALERTS, tenantId, tenantId, tenantId);
    }

    /** 查询租户级配额快照。 */
    public Map<String, Object> tenantQuota(long tenantId) {
        return jdbc.queryForMap(TENANT_QUOTA, tenantId);
    }

    /** 将聚合查询的 SQL NULL 统一转换为零，避免前端收到 null 数值。 */
    private long count(String sql, long tenantId) {
        Long value = jdbc.queryForObject(sql, Long.class, tenantId);
        return value == null ? 0L : value;
    }
}
