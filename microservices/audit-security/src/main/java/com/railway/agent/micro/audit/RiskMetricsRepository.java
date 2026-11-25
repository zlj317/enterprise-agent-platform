package com.railway.agent.micro.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 风控命中指标的数据访问层。 */
@Repository
public class RiskMetricsRepository {
    /** 风控命中查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public RiskMetricsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 统计当前租户的有效风控命中数。 */
    public long countHits(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_risk_hit WHERE tenant_id=? AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }
}
