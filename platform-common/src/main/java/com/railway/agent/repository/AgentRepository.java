package com.railway.agent.repository;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
 * Agent 会话、反馈和应用版本命令仓库。
 *
 * <p>所有 SQL、租户条件、软删除过滤和行映射集中在这里；动态回滚列只能来自固定白名单。
 * Service 负责事务和编排，Controller 不接触数据库。</p>
 */
@ConditionalOnProperty(prefix = "app.features", name = "agent", havingValue = "true")
@Repository
public class AgentRepository {
    /** 查询当前租户的会话。 */
    private static final String SESSION = "SELECT * FROM agt_session WHERE session_id=? AND tenant_id=? AND del_flag=0";
    /** 仅更新属于当前用户有效会话的消息反馈。 */
    private static final String FEEDBACK = """
            UPDATE agt_message m SET feedback=?,update_time=? WHERE msg_id=? AND tenant_id=? AND del_flag=0
            AND EXISTS (SELECT 1 FROM agt_session s WHERE s.session_id=m.session_id AND s.user_id=? AND s.del_flag=0)
            """;
    /** 查询当前租户的应用配置。 */
    private static final String APP = "SELECT * FROM agt_app WHERE app_id=? AND tenant_id=? AND del_flag=0";
    /** 插入不可变应用快照。 */
    private static final String INSERT_VERSION = """
            INSERT INTO agt_app_version(version_id,tenant_id,app_id,version_no,snapshot,change_note,operator_id,
            create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,0)
            """;
    /** 更新应用发布指针。 */
    private static final String PUBLISH = "UPDATE agt_app SET status=1,published_version=?,update_time=? WHERE app_id=? AND tenant_id=?";
    /** 查询租户拥有的应用快照。 */
    private static final String VERSION = "SELECT * FROM agt_app_version WHERE version_id=? AND app_id=? AND tenant_id=? AND del_flag=0";
    /** 回滚允许恢复的业务列；身份、审计和版本指针禁止恢复。 */
    private static final Set<String> RESTORABLE_COLUMNS = Set.of(
            "app_code", "app_name", "app_type", "icon", "category", "description", "welcome_message",
            "system_prompt", "prompt_version_id", "model_config_id", "kb_dataset_ids", "memory_policy",
            "memory_window", "max_iterations", "token_budget", "timeout_ms", "concurrency_limit",
            "temperature", "max_tokens", "status", "config_json"
    );
    /** 位置参数 JDBC。 */
    private final JdbcTemplate jdbc;
    /** 回滚快照使用命名参数绑定。 */
    private final NamedParameterJdbcTemplate named;

    /** 基于同一数据源构造命名参数访问器。 */
    public AgentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    /** 查询会话；不存在时返回 null，由 Service 转换为统一 404。 */
    public Map<String, Object> session(long sessionId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(SESSION, sessionId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 更新消息反馈并返回受影响行数。 */
    public int updateFeedback(long messageId, long tenantId, long userId, int feedback) {
        return jdbc.update(FEEDBACK, feedback, LocalDateTime.now(), messageId, tenantId, userId);
    }

    /** 查询应用；不存在时返回 null。 */
    public Map<String, Object> app(long appId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(APP, appId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 写入一条应用版本快照。 */
    public void insertVersion(long versionId, long tenantId, long appId, int versionNo,
                              String snapshot, String changeNote, long operatorId) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update(INSERT_VERSION, versionId, tenantId, appId, versionNo, snapshot,
                changeNote, operatorId, now, now, operatorId);
    }

    /** 将应用标记为已发布并推进版本号。 */
    public void markPublished(long appId, long tenantId, int versionNo) {
        jdbc.update(PUBLISH, versionNo, LocalDateTime.now(), appId, tenantId);
    }

    /** 查询租户拥有的版本快照。 */
    public Map<String, Object> version(long versionId, long appId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(VERSION, versionId, appId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 按白名单恢复快照业务列，值全部使用命名参数绑定。 */
    public void restore(long appId, long tenantId, Map<String, Object> snapshot) {
        Map<String, Object> allowed = new LinkedHashMap<>();
        snapshot.forEach((column, value) -> {
            if (RESTORABLE_COLUMNS.contains(column)) {
                allowed.put(column, value);
            }
        });
        if (allowed.isEmpty()) {
            throw new IllegalArgumentException("Application snapshot contains no restorable fields");
        }
        String assignments = String.join(",", allowed.keySet().stream()
                .map(column -> column + "=:" + column).toList());
        MapSqlParameterSource params = new MapSqlParameterSource(allowed)
                .addValue("appId", appId).addValue("tenantId", tenantId)
                .addValue("updateTime", LocalDateTime.now());
        named.update("UPDATE agt_app SET " + assignments + ",update_time=:updateTime "
                + "WHERE app_id=:appId AND tenant_id=:tenantId", params);
    }

    /** 将可信快照的 camelCase 键规范化为数据库列名。 */
    public Map<String, Object> snakeCase(Map<String, Object> snapshot) {
        Map<String, Object> result = new LinkedHashMap<>();
        snapshot.forEach((key, value) -> result.put(
                key.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT), value));
        return result;
    }
}
