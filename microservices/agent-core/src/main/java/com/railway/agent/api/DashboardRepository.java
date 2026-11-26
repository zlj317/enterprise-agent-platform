package com.railway.agent.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/** Agent 核心仪表盘本地指标的数据访问层。 */
@Repository
public class DashboardRepository {
    /** Agent 领域统计查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public DashboardRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 统计已发布应用数。 */
    public long publishedApps(long tenantId) {
        return count("SELECT COUNT(*) FROM agt_app WHERE tenant_id=? AND del_flag=0 AND status=1", tenantId);
    }

    /** 统计会话数。 */
    public long sessions(long tenantId) {
        return count("SELECT COUNT(*) FROM agt_session WHERE tenant_id=? AND del_flag=0", tenantId);
    }

    /** 统计运行数。 */
    public long runs(long tenantId) {
        return count("SELECT COUNT(*) FROM agt_run WHERE tenant_id=? AND del_flag=0", tenantId);
    }

    /** 统计成功运行数。 */
    public long successfulRuns(long tenantId) {
        return count("SELECT COUNT(*) FROM agt_run WHERE tenant_id=? AND del_flag=0 AND state='SUCCESS'", tenantId);
    }

    /** 执行固定口径计数查询并处理空结果。 */
    private long count(String sql, long tenantId) {
        Long value = jdbc.queryForObject(sql, Long.class, tenantId);
        return value == null ? 0 : value;
    }

    /** 返回租户应用运行排行，供 Service 补充跨服务 Token 数据。 */
    public List<Map<String, Object>> appRanking(long tenantId) {
        return jdbc.queryForList("""
                SELECT agt_app.app_id AS app_id,agt_app.app_name AS app_name,COUNT(agt_run.run_id) AS runs FROM agt_app
                LEFT JOIN agt_run ON agt_run.app_id=agt_app.app_id AND agt_run.del_flag=0
                WHERE agt_app.tenant_id=? AND agt_app.del_flag=0
                GROUP BY agt_app.app_id,agt_app.app_name ORDER BY runs DESC
                """, tenantId);
    }
}
