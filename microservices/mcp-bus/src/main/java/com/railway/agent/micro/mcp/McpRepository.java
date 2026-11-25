package com.railway.agent.micro.mcp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * MCP 工具解析与运行记录的数据访问层。
 *
 * <p>所有工具查询都强制携带租户条件，IN 列表只生成占位符而不拼接业务值，
 * 从而避免跨租户读取和 SQL 注入。</p>
 */
@Repository
public class McpRepository {
    /** 参数化工具查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板，控制器不再直接接触数据库。 */
    public McpRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 解析租户内已审批或已上线的一组工具。 */
    public List<Map<String, Object>> resolveTools(long tenantId, List<Long> toolIds) {
        if (toolIds == null || toolIds.isEmpty()) {
            return Collections.emptyList();
        }
        String placeholders = toolIds.stream().map(id -> "?").collect(Collectors.joining(","));
        List<Object> params = new java.util.ArrayList<>();
        params.add(tenantId);
        params.addAll(toolIds);
        return jdbc.queryForList("SELECT * FROM agt_tool WHERE tenant_id=? AND tool_id IN (" + placeholders + ") "
                + "AND del_flag=0 AND status IN ('APPROVED','ONLINE')", params.toArray());
    }

    /** 返回一次运行中成功调用过的工具编码，供审计和结果摘要使用。 */
    public List<String> successfulToolCodes(long tenantId, long runId) {
        return jdbc.queryForList("""
                SELECT DISTINCT tool_code FROM agt_tool_invoke_log
                WHERE run_id=? AND tenant_id=? AND status='SUCCESS' AND del_flag=0 ORDER BY tool_code
                """, String.class, runId, tenantId);
    }
}
