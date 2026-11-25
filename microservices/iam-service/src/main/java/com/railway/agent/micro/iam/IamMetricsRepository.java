package com.railway.agent.micro.iam;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** IAM 内部指标与临时工具授权检查的数据访问层。 */
@Repository
public class IamMetricsRepository {
    /** 身份与授权查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public IamMetricsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 统计启用中的用户数。 */
    public long activeUsers(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user WHERE tenant_id=? AND status=1 AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }

    /** 统计待处理审批数。 */
    public long pendingApprovals(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_approval WHERE tenant_id=? AND state='PENDING' AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }

    /** 判断用户当前是否拥有生效中的临时工具授权。 */
    public boolean hasActiveToolGrant(long tenantId, long userId, String toolCode) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_tool_grant WHERE tenant_id=? AND user_id=? AND tool_code=? AND status=1
                AND start_time<=CURRENT_TIMESTAMP AND (expire_time IS NULL OR expire_time>CURRENT_TIMESTAMP) AND del_flag=0
                """, Long.class, tenantId, userId, toolCode);
        return count != null && count > 0;
    }
}
