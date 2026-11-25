package com.railway.agent.micro;

import com.railway.agent.common.SnowflakeId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Map;

/** 领域服务通过同一 outbox 表发布最终一致性事件，调度器负责可靠重试。 */
@Service
public class OutboxService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public OutboxService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public long append(String eventType, long tenantId, long userId, long aggregateId, Map<String, Object> payload) {
        long eventId = SnowflakeId.next();
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> eventPayload = new java.util.LinkedHashMap<>(payload == null ? Map.of() : payload);
        // 事件 ID 同时进入载荷，消费者无需依赖外层信封即可实现幂等。
        eventPayload.put("eventId", eventId);
        try {
            jdbc.update("""
                    INSERT INTO agt_event_outbox(event_id,aggregate_id,event_type,tenant_id,user_id,payload,
                    state,retry_count,next_retry_time,published_time,create_time,update_time,del_flag)
                    VALUES(?,?,?,?,?,?,'NEW',0,?,NULL,?,?,0)
                    """, eventId, aggregateId, eventType, tenantId, userId, objectMapper.writeValueAsString(eventPayload), now, now, now);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to append outbox event", ex);
        }
        return eventId;
    }
}
