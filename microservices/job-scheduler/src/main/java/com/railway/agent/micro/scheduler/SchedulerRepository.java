package com.railway.agent.micro.scheduler;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.Map;

/** 调度服务内部指标的数据访问层。 */
@Repository
public class SchedulerRepository {
    /** 事件发件箱查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public SchedulerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 一次查询聚合待发送、失败和已发布事件数量。 */
    public Map<String, Object> metrics(long tenantId) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN state='NEW' THEN 1 ELSE 0 END),0) pending,
                       COALESCE(SUM(CASE WHEN state='FAILED' THEN 1 ELSE 0 END),0) failed,
                       COALESCE(SUM(CASE WHEN state='PUBLISHED' THEN 1 ELSE 0 END),0) published
                FROM agt_event_outbox WHERE tenant_id=? AND del_flag=0
                """, tenantId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pending", ((Number) row.getOrDefault("pending", 0)).longValue());
        result.put("failed", ((Number) row.getOrDefault("failed", 0)).longValue());
        result.put("published", ((Number) row.getOrDefault("published", 0)).longValue());
        return result;
    }
}
