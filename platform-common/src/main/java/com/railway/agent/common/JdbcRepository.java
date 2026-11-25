package com.railway.agent.common;

import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 两套部署共用的通用租户级 CRUD 仓库。
 *
 * <p>这里只提供表名白名单、字段转换和参数绑定能力，不包含某个 Controller 的业务编排。
 * 表名与主键列只能来自可信代码，所有租户条件和业务值都通过参数绑定，避免 SQL 注入。</p>
 */
@Repository
public class JdbcRepository {
    /** 通用资源 API 允许访问的数据表；客户端资源键必须先经过服务注册表映射。 */
    private static final Set<String> TABLES = Set.of(
            "sys_tenant", "sys_org", "sys_dept", "sys_user", "sys_user_group", "sys_group_member",
            "sys_role", "sys_user_role", "sys_perm", "sys_role_perm", "sys_data_scope", "sys_tenant_quota",
            "sys_approval", "sys_approval_node", "sys_tool_grant", "sys_export_log", "sys_bill",
            "sys_change_record", "sys_webhook", "sys_oauth_client", "sys_dict", "sys_lifecycle_policy",
            "sys_dr_plan", "sys_compliance_item", "agt_audit_log", "agt_risk_rule", "agt_risk_hit",
            "agt_app", "agt_app_version", "agt_app_tool", "agt_prompt_template", "agt_prompt_version", "agt_prompt_fragment",
            "agt_prompt_abtest", "agt_mcp_server", "agt_tool", "agt_session", "agt_message",
            "agt_run", "agt_step", "agt_workflow_task", "agt_memory", "kb_dataset",
            "kb_document", "kb_chunk", "kb_archive_log", "agt_model_config", "agt_model_route",
            "agt_token_usage", "agt_tool_invoke_log", "agt_eval_case", "agt_eval_run", "agt_eval_result"
    );
    /** 单页默认上限，防止通用列表接口被用于无界导出。 */
    private static final int MAX_PAGE_SIZE = 500;
    /** 位置参数 JDBC 模板。 */
    private final JdbcTemplate jdbc;
    /** 命名参数 JDBC 模板，用于动态列名但仍绑定全部字段值的 CRUD。 */
    private final NamedParameterJdbcTemplate named;

    /** 使用同一个数据源构造两种 JDBC 访问方式。 */
    public JdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    /** 按创建时间倒序返回规范化后的租户内一页记录。 */
    public List<Map<String, Object>> list(String table, long tenantId, int page, int size) {
        validate(table);
        PageRequest request = PageRequest.normalize(page, size, MAX_PAGE_SIZE);
        return named.queryForList("SELECT * FROM " + table
                        + " WHERE tenant_id=:tenant AND del_flag=0 ORDER BY create_time DESC, 1 DESC LIMIT :limit OFFSET :offset",
                new MapSqlParameterSource().addValue("tenant", tenantId)
                        .addValue("limit", request.size()).addValue("offset", request.offset()))
                .stream().map(this::camel).toList();
    }

    /** 返回租户内全部未删除记录；调用方必须限制结果规模。 */
    public List<Map<String, Object>> all(String table, long tenantId) {
        validate(table);
        return named.queryForList("SELECT * FROM " + table
                        + " WHERE tenant_id=:tenant AND del_flag=0 ORDER BY create_time DESC, 1 DESC",
                new MapSqlParameterSource().addValue("tenant", tenantId))
                .stream().map(this::camel).toList();
    }

    /** 统计白名单表内当前租户的未删除记录数。 */
    public long count(String table, long tenantId) {
        validate(table);
        Long value = named.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=:tenant AND del_flag=0",
                new MapSqlParameterSource().addValue("tenant", tenantId), Long.class);
        return value == null ? 0L : value;
    }

    /** 查询当前租户拥有的单条记录；跨租户与已删除记录都返回 null。 */
    public Map<String, Object> get(String table, String idColumn, long id, long tenantId) {
        validate(table);
        validateIdentifier(idColumn);
        List<Map<String, Object>> rows = named.query("SELECT * FROM " + table + " WHERE " + idColumn
                        + "=:id AND tenant_id=:tenant AND del_flag=0",
                new MapSqlParameterSource().addValue("id", id).addValue("tenant", tenantId),
                new ColumnMapRowMapper());
        return rows.isEmpty() ? null : camel(rows.get(0));
    }

    /** 插入记录并强制补充租户、删除标记、审计时间和主键。 */
    public Map<String, Object> insert(String table, String idColumn, long tenantId, Map<String, Object> values) {
        validate(table);
        validateIdentifier(idColumn);
        Map<String, Object> row = new LinkedHashMap<>(camel(values));
        String primaryKey = camel(idColumn);
        // 客户端载荷不能覆盖租户、删除状态和审计归属。
        row.put("tenantId", tenantId);
        row.putIfAbsent("delFlag", 0);
        row.put("createTime", LocalDateTime.now());
        row.put("updateTime", LocalDateTime.now());
        row.putIfAbsent("createBy", CurrentUserContext.userId());
        Object suppliedId = row.get(primaryKey);
        long id = suppliedId instanceof Number number ? number.longValue()
                : suppliedId instanceof String text && !text.isBlank() ? Long.parseLong(text) : SnowflakeId.next();
        row.remove(idColumn);
        row.put(primaryKey, id);
        String columns = String.join(", ", row.keySet().stream().map(this::snake).toList());
        String params = String.join(", ", row.keySet().stream().map(key -> ":" + key).toList());
        named.update("INSERT INTO " + table + " (" + columns + ") VALUES (" + params + ")", new MapSqlParameterSource(row));
        return get(table, idColumn, id, tenantId);
    }

    /** 更新当前租户拥有的记录，并禁止客户端修改主键与 tenant_id。 */
    public Map<String, Object> update(String table, String idColumn, long id, long tenantId, Map<String, Object> values) {
        validate(table);
        validateIdentifier(idColumn);
        if (get(table, idColumn, id, tenantId) == null) {
            throw ApiException.notFound("Resource not found");
        }
        Map<String, Object> row = new LinkedHashMap<>(camel(values));
        row.remove(idColumn);
        row.remove(camel(idColumn));
        row.remove("tenantId");
        row.remove("delFlag");
        row.put("updateTime", LocalDateTime.now());
        // 空更新只刷新更新时间，避免生成不合法的 SET 子句。
        if (row.size() == 1) {
            named.update("UPDATE " + table + " SET update_time=:updateTime WHERE " + idColumn + "=:id AND tenant_id=:tenant",
                    new MapSqlParameterSource(row).addValue("id", id).addValue("tenant", tenantId));
        } else {
            String assignments = String.join(", ", row.keySet().stream()
                    .map(key -> snake(key) + "=:" + key).toList());
            named.update("UPDATE " + table + " SET " + assignments + " WHERE " + idColumn + "=:id AND tenant_id=:tenant",
                    new MapSqlParameterSource(row).addValue("id", id).addValue("tenant", tenantId));
        }
        return get(table, idColumn, id, tenantId);
    }

    /** 软删除记录，保留历史数据供审计和追溯使用。 */
    public void softDelete(String table, String idColumn, long id, long tenantId) {
        validate(table);
        validateIdentifier(idColumn);
        named.update("UPDATE " + table + " SET del_flag=1, update_time=:now WHERE " + idColumn + "=:id AND tenant_id=:tenant",
                new MapSqlParameterSource().addValue("id", id).addValue("tenant", tenantId)
                        .addValue("now", LocalDateTime.now()));
    }

    /** 执行可信服务代码提供的参数化更新；不允许拼接客户端值。 */
    public void execute(String sql, Map<String, Object> params) {
        named.update(sql, new MapSqlParameterSource(params));
    }

    /** 执行可信服务代码提供的参数化查询；调用方负责补充租户条件。 */
    public <T> List<T> query(String sql, Map<String, Object> params, Class<T> type) {
        return named.queryForList(sql, new MapSqlParameterSource(params), type);
    }

    /** 返回参数化查询的第一行，空结果返回 null。 */
    public <T> T queryOne(String sql, Map<String, Object> params, Class<T> type) {
        List<T> values = query(sql, params, type);
        return values.isEmpty() ? null : values.get(0);
    }

    /** 向需要平台分布式 ID 的领域服务暴露 ID 分配能力。 */
    public long nextId() {
        return SnowflakeId.next();
    }

    /** 校验动态 SQL 中出现的表名，拒绝任何未经注册的标识符。 */
    private void validate(String table) {
        if (!TABLES.contains(table)) {
            throw ApiException.badRequest("Unsupported resource type");
        }
        validateIdentifier(table);
    }

    /** 动态列名只允许小写字母、数字和下划线，从源头阻断标识符注入。 */
    private void validateIdentifier(String identifier) {
        if (identifier == null || !identifier.matches("[a-z][a-z0-9_]*")) {
            throw ApiException.badRequest("Unsupported resource identifier");
        }
    }

    /** 将 camelCase 键转换为 snake_case 列名。 */
    private String snake(String key) {
        return key.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    /** 将单个 snake_case 列名转换为 camelCase。 */
    private String camel(String key) {
        StringBuilder result = new StringBuilder();
        boolean upper = false;
        for (char c : key.toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                result.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return result.toString();
    }

    /** 转换单行数据库列名。 */
    private Map<String, Object> camel(Map<String, Object> source) {
        Map<String, Object> target = new LinkedHashMap<>();
        source.forEach((key, value) -> target.put(camel(key), value));
        return target;
    }

    /** 按既有 API 契约把 camelCase 键转回 snake_case。 */
    public Map<String, Object> snakeCase(Map<String, Object> source) {
        Map<String, Object> target = new LinkedHashMap<>();
        source.forEach((key, value) -> target.put(snake(key), value));
        return target;
    }

    /** 批量转换响应行键名。 */
    public List<Map<String, Object>> snakeCase(List<Map<String, Object>> source) {
        return source.stream().map(this::snakeCase).toList();
    }
}
