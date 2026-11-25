package com.railway.agent.micro.agent;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Agent 生命周期、运行指标和评测汇总的数据访问层。
 *
 * <p>可清理表由枚举白名单固定，SQL 只拼接可信表名；租户和截止时间始终使用参数绑定。</p>
 */
@Repository
public class AgentLifecycleRepository {
    /** Agent 领域表查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public AgentLifecycleRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 统计初始化、运行中或等待工具的运行数。 */
    public long activeRuns(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_run WHERE tenant_id=? AND state IN ('INIT','RUNNING','WAIT_TOOL') AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }

    /** 汇总评测均分、运行数和成功完成数。 */
    public Map<String, Object> evaluationSummary(long tenantId) {
        return jdbc.queryForMap("""
                SELECT COALESCE(AVG(avg_score),0) avgScore,COUNT(*) runs,
                       COALESCE(SUM(CASE WHEN state='SUCCESS' THEN 1 ELSE 0 END),0) completed
                FROM agt_eval_run WHERE tenant_id=? AND del_flag=0
                """, tenantId);
    }

    /** 按白名单资源类型软删除截止时间前的记录。 */
    public int purge(long tenantId, ResourceType type, LocalDateTime before) {
        return jdbc.update("UPDATE " + type.table
                        + " SET del_flag=1,update_time=? WHERE tenant_id=? AND create_time<? AND del_flag=0",
                LocalDateTime.now(), tenantId, before);
    }

    /** 生命周期接口允许清理的 Agent 资源及其真实表名。 */
    public enum ResourceType {
        /** 会话。 */
        SESSION("agt_session"),
        /** 执行步骤。 */
        STEP("agt_step"),
        /** 记忆。 */
        MEMORY("agt_memory"),
        /** 消息。 */
        MESSAGE("agt_message"),
        /** 运行记录。 */
        RUN("agt_run");

        /** 只允许枚举内部提供的可信 SQL 标识符。 */
        private final String table;

        /** 绑定资源类型与表名，禁止外部任意指定。 */
        ResourceType(String table) {
            this.table = table;
        }
    }
}
