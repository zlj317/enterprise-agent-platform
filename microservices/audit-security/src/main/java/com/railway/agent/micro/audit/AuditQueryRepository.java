package com.railway.agent.micro.audit;

import com.railway.agent.common.PageRequest;
import com.railway.agent.common.PageResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 审计查询、导出和治理报表的数据访问层。 */
@Repository
public class AuditQueryRepository {
    /** 审计与合规查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public AuditQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按动作、用户和资源类型分页查询审计记录。 */
    public PageResult<Map<String, Object>> page(long tenantId, String action, Long userId,
                                                String resourceType, PageRequest request) {
        StringBuilder where = new StringBuilder("tenant_id=? AND del_flag=0");
        List<Object> params = new ArrayList<>(List.of(tenantId));
        if (action != null && !action.isBlank()) {
            where.append(" AND action=?");
            params.add(action);
        }
        if (userId != null) {
            where.append(" AND user_id=?");
            params.add(userId);
        }
        if (resourceType != null && !resourceType.isBlank()) {
            where.append(" AND resource_type=?");
            params.add(resourceType);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM agt_audit_log WHERE " + where,
                Long.class, params.toArray());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(request.size());
        pageParams.add(request.offset());
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM agt_audit_log WHERE " + where
                + " ORDER BY create_time DESC,log_id DESC LIMIT ? OFFSET ?", pageParams.toArray());
        return PageResult.of(rows, total == null ? 0 : total, request.page(), request.size());
    }

    /** 按哈希链顺序读取受上限约束的导出数据。 */
    public List<Map<String, Object>> exportRows(long tenantId, int maxRows) {
        return jdbc.queryForList("SELECT * FROM agt_audit_log WHERE tenant_id=? AND del_flag=0 ORDER BY create_time,log_id LIMIT ?",
                tenantId, Math.max(maxRows, 1));
    }

    /** 统计当前租户的风控命中数。 */
    public long riskHits(long tenantId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM agt_risk_hit WHERE tenant_id=? AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }

    /** 按状态汇总合规检查项。 */
    public List<Map<String, Object>> compliance(long tenantId) {
        return jdbc.queryForList("SELECT status,COUNT(*) count FROM sys_compliance_item WHERE tenant_id=? AND del_flag=0 GROUP BY status",
                tenantId);
    }
}
