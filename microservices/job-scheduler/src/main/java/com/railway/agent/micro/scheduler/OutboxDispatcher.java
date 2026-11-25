package com.railway.agent.micro.scheduler;

import com.railway.agent.micro.SignedInternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 扫描 outbox 并至少一次投递；消费者按 eventId 去重，失败采用指数退避。 */
@Component
public class OutboxDispatcher {
    private final JdbcTemplate jdbc;
    private final SignedInternalClient internal;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final int maxRetries;
    /** 重试采用指数退避；上限用于避免下游长时间不可用时产生过大的下次执行间隔。 */
    private final long retryBaseSeconds;
    private final long retryMaxSeconds;
    /** 已发布事件的软删除保留期；消费去重记录不受该清理策略影响。 */
    private final long retentionDays;

    public OutboxDispatcher(JdbcTemplate jdbc, SignedInternalClient internal, ObjectMapper objectMapper,
                            @Value("${app.scheduler.batch-size:50}") int batchSize,
                            @Value("${app.scheduler.max-retries:10}") int maxRetries,
                            @Value("${app.scheduler.retry-base-seconds:5}") long retryBaseSeconds,
                            @Value("${app.scheduler.retry-max-seconds:300}") long retryMaxSeconds,
                            @Value("${app.scheduler.retention-days:7}") long retentionDays) {
        this.jdbc = jdbc;
        this.internal = internal;
        this.objectMapper = objectMapper;
        this.batchSize = Math.max(1, Math.min(batchSize, 500));
        this.maxRetries = Math.max(1, maxRetries);
        this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
        this.retryMaxSeconds = Math.max(this.retryBaseSeconds, retryMaxSeconds);
        this.retentionDays = Math.max(1, retentionDays);
    }

    @Scheduled(initialDelayString = "${app.scheduler.initial-delay-ms:5000}",
            fixedDelayString = "${app.scheduler.poll-interval-ms:5000}")
    public void dispatch() {
        jdbc.queryForList("""
                SELECT * FROM agt_event_outbox WHERE state='NEW' AND del_flag=0
                AND next_retry_time<=CURRENT_TIMESTAMP ORDER BY next_retry_time,event_id LIMIT ?
                """, batchSize).forEach(this::deliver);
    }

    /** 按配置保留期软删除已发布事件，消费幂等记录继续保留。 */
    @Scheduled(initialDelayString = "${app.scheduler.cleanup-initial-delay-ms:60000}",
            fixedDelayString = "${app.scheduler.cleanup-interval-ms:86400000}")
    public void cleanup() {
        jdbc.update("""
                UPDATE agt_event_outbox SET del_flag=1,update_time=CURRENT_TIMESTAMP
                WHERE state='PUBLISHED' AND published_time<? AND del_flag=0
                """, LocalDateTime.now().minusDays(retentionDays));
    }

    private void deliver(Map<String, Object> event) {
        long eventId = ((Number) event.get("event_id")).longValue();
        long tenantId = ((Number) event.get("tenant_id")).longValue();
        int retries = ((Number) event.get("retry_count")).intValue();
        try {
            Map<String, Object> payload = objectMapper.readValue(String.valueOf(event.get("payload")), Map.class);
            payload.putIfAbsent("eventId", eventId);
            String type = String.valueOf(event.get("event_type"));
            switch (type) {
                case "AGENT_RUN_COMPLETED" -> internal.postAs("resource-quota", "/internal/quota/consume",
                        payload, tenantId, Void.class);
                case "AUDIT_RECORD" -> internal.postAs("audit-security", "/internal/audit/records",
                        payload, tenantId, Void.class);
                default -> throw new IllegalStateException("Unsupported outbox event type: " + type);
            }
            LocalDateTime now = LocalDateTime.now();
            jdbc.update("""
                    UPDATE agt_event_outbox SET state='PUBLISHED',published_time=?,update_time=?
                    WHERE event_id=? AND state='NEW'
                    """, now, now, eventId);
        } catch (RuntimeException ex) {
            int nextRetry = retries + 1;
            LocalDateTime now = LocalDateTime.now();
            if (nextRetry >= maxRetries) {
                jdbc.update("""
                        UPDATE agt_event_outbox SET state='FAILED',retry_count=?,update_time=?
                        WHERE event_id=? AND state='NEW'
                        """, nextRetry, now, eventId);
            } else {
                long delaySeconds = retryDelaySeconds(nextRetry);
                jdbc.update("""
                        UPDATE agt_event_outbox SET retry_count=?,next_retry_time=?,update_time=?
                        WHERE event_id=? AND state='NEW'
                        """, nextRetry, now.plusSeconds(delaySeconds), now, eventId);
            }
        }
    }

    /** 逐次倍增并在乘法前检查上限，避免大重试次数导致 long 溢出。 */
    private long retryDelaySeconds(int retryNumber) {
        long delay = retryBaseSeconds;
        for (int attempt = 0; attempt < retryNumber && delay < retryMaxSeconds; attempt++) {
            delay = delay > retryMaxSeconds / 2 ? retryMaxSeconds : delay * 2;
        }
        return Math.min(delay, retryMaxSeconds);
    }
}
