package com.railway.agent.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 两套部署共用的审计哈希链仓库。
 *
 * <p>审计表属于平台基础表，因此 SQL 集中在共享模块；业务表的 SQL 仍留在领域 Repository。
 * 当前以进程内租户锁保证单实例追加顺序，集群化时必须升级为数据库或分布式锁。</p>
 */
@Repository
public class AuditRepository {
    /** 追加与校验共用的毫秒时间格式，调整会破坏已存哈希链。 */
    private static final DateTimeFormatter AUDIT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    /** 空审计链的创世哈希。 */
    private static final String GENESIS = "0".repeat(64);
    /** 访问审计链。 */
    private final JdbcTemplate jdbc;
    /** 每个租户一把锁，防止并发追加选中同一个前驱。 */
    private final Map<Long, Object> locks = new ConcurrentHashMap<>();

    /** 注入 JDBC 模板。 */
    public AuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 追加一条审计记录；detailJson 必须由调用方先完成脱敏和序列化。 */
    public void append(long tenantId, long userId, String action, String resourceType,
                       String resourceId, String detailJson, String source) {
        Object lock = locks.computeIfAbsent(tenantId, ignored -> new Object());
        synchronized (lock) {
            List<Map<String, Object>> latest = jdbc.queryForList(
                    "SELECT cur_hash FROM agt_audit_log WHERE tenant_id=? ORDER BY create_time DESC,log_id DESC LIMIT 1",
                    tenantId);
            String previous = latest.isEmpty() ? GENESIS : String.valueOf(latest.get(0).get("cur_hash"));
            LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            // 字段和分隔符顺序是已持久化的校验契约，不可随意调整。
            String payload = previous + "|" + tenantId + "|" + userId + "|" + action + "|" + resourceType
                    + "|" + resourceId + "|" + detailJson + "|" + AUDIT_TIME.format(now);
            String hash = sha256(payload);
            jdbc.update("""
                    INSERT INTO agt_audit_log(log_id,tenant_id,user_id,action,resource_type,resource_id,
                    detail,source,ip,user_agent,prev_hash,cur_hash,create_time,update_time,del_flag)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)
                    """, SnowflakeId.next(), tenantId, userId, action, resourceType, resourceId,
                    detailJson == null ? "{}" : detailJson, source, "127.0.0.1", "platform-console",
                    previous, hash, now, now);
        }
    }

    /** 按链顺序重算全部记录并返回第一条完整性断裂位置。 */
    public Map<String, Object> verify(long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_audit_log WHERE tenant_id=? AND del_flag=0 ORDER BY create_time,log_id", tenantId);
        String previous = GENESIS;
        int checked = 0;
        for (Map<String, Object> row : rows) {
            String payload = previous + "|" + row.get("tenant_id") + "|" + row.get("user_id") + "|"
                    + row.get("action") + "|" + row.get("resource_type") + "|" + row.get("resource_id") + "|"
                    + row.get("detail") + "|" + auditTime(row.get("create_time"));
            String expected = sha256(payload);
            if (!expected.equals(row.get("cur_hash")) || !previous.equals(row.get("prev_hash"))) {
                return Map.of("valid", false, "checked", checked, "failedLogId", row.get("log_id"),
                        "message", "Hash chain mismatch detected");
            }
            previous = expected;
            checked++;
        }
        return Map.of("valid", true, "checked", checked, "message", "All audit records are intact");
    }

    /** 将 JDBC 时间值规范化为追加时使用的字符串格式。 */
    private String auditTime(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return AUDIT_TIME.format(dateTime);
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return AUDIT_TIME.format(timestamp.toLocalDateTime());
        }
        return AUDIT_TIME.format(LocalDateTime.parse(String.valueOf(value).replace('T', ' ')));
    }

    /** 对 UTF-8 载荷计算小写十六进制 SHA-256。 */
    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to calculate audit hash", ex);
        }
    }
}
