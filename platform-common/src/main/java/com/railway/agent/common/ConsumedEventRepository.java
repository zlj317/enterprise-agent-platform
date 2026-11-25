package com.railway.agent.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 平台事件消费记录的统一数据访问层。
 *
 * <p>{@code agt_event_consumed} 由多个服务共享，用于保证消息至少投递一次时业务副作用只执行一次。
 * SQL 集中在公共模块，但调用方仍必须在自身事务中完成“检查、执行业务、写入消费记录”。</p>
 */
@Repository
public class ConsumedEventRepository {
    /** 参数化事件去重访问器。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板；本类不感知具体业务表。 */
    public ConsumedEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 判断指定消费者是否已经处理过事件。 */
    public boolean isConsumed(String consumer, long eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_event_consumed WHERE event_id=? AND consumer=?",
                Integer.class, eventId, consumer);
        return count != null && count > 0;
    }

    /** 写入消费标记；唯一键冲突由数据库兜底并发重复投递。 */
    public void markConsumed(String consumer, long tenantId, long eventId) {
        jdbc.update("INSERT INTO agt_event_consumed(event_id,consumer,tenant_id) VALUES(?,?,?)",
                eventId, consumer, tenantId);
    }
}
