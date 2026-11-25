package com.railway.agent.micro.rag;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/**
 * RAG 生命周期与任务指标的数据访问层。
 *
 * <p>文档软删除和分块物理删除必须由 Service 事务包裹，避免只完成一半清理。</p>
 */
@Repository
public class RagLifecycleRepository {
    /** 参数化文档和任务查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public RagLifecycleRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 软删除截止时间前的文档，并同步删除其分块。 */
    public int purgeDocuments(long tenantId, LocalDateTime before) {
        int affected = jdbc.update("UPDATE kb_document SET del_flag=1,update_time=? WHERE tenant_id=? AND create_time<? AND del_flag=0",
                LocalDateTime.now(), tenantId, before);
        jdbc.update("DELETE FROM kb_chunk WHERE tenant_id=? AND doc_id IN (SELECT doc_id FROM kb_document WHERE tenant_id=? AND del_flag=1 AND create_time<?)",
                tenantId, tenantId, before);
        return affected;
    }

    /** 统计当前租户正在运行的知识工作流任务。 */
    public long runningTasks(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_workflow_task WHERE tenant_id=? AND state='RUNNING' AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }
}
