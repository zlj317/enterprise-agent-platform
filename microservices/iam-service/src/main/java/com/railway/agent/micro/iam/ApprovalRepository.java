package com.railway.agent.micro.iam;

import com.railway.agent.common.SnowflakeId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** IAM 审批状态、审批节点和临时工具授权的数据访问层。 */
@Repository
public class ApprovalRepository {
    /** 审批与授权查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public ApprovalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 读取租户内未删除的审批。 */
    public Map<String, Object> find(long approvalId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sys_approval WHERE approval_id=? AND tenant_id=? AND del_flag=0",
                approvalId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 更新审批最终状态和完成时间。 */
    public void updateDecision(long approvalId, long tenantId, String state, LocalDateTime now) {
        jdbc.update("UPDATE sys_approval SET state=?,finish_time=?,update_time=? WHERE approval_id=? AND tenant_id=?",
                state, now, now, approvalId, tenantId);
    }

    /** 更新该审批尚未处理的节点。 */
    public void updatePendingNode(long approvalId, long tenantId, String action, String comment, LocalDateTime now) {
        jdbc.update("UPDATE sys_approval_node SET action=?,comment=?,action_time=?,update_time=? WHERE approval_id=? AND tenant_id=? AND action IS NULL",
                action, comment, now, now, approvalId, tenantId);
    }

    /** 审批通过后写入临时工具授权。 */
    public void insertToolGrant(long tenantId, long applicantId, String toolCode, long approvalId,
                                long operatorId, LocalDateTime start, LocalDateTime expire) {
        jdbc.update("""
                INSERT INTO sys_tool_grant(grant_id,tenant_id,user_id,tool_code,grant_type,start_time,expire_time,
                approval_id,status,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,'TEMP',?,?,?,1,?,?,?,0)
                """, SnowflakeId.next(), tenantId, applicantId, toolCode, start, expire,
                approvalId, start, start, operatorId);
    }
}
