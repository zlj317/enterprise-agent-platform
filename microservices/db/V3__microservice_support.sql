-- 微服务版增量结构：持久会话、可靠事件outbox和幂等消费记录。
-- 该脚本兼容 H2 MySQL 模式与 MySQL 8.4，不重复定义既有领域表。

CREATE TABLE IF NOT EXISTS sys_auth_session (
 token_hash VARCHAR(64) PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 username VARCHAR(64) NOT NULL,
 display_name VARCHAR(128) NOT NULL,
 role_codes VARCHAR(512) NOT NULL,
 permissions CLOB NOT NULL,
 expires_at TIMESTAMP(3) NOT NULL,
 last_seen_time TIMESTAMP(3) NOT NULL,
 create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 del_flag INT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_auth_session_tenant ON sys_auth_session(tenant_id, user_id, del_flag);
CREATE INDEX IF NOT EXISTS idx_auth_session_expiry ON sys_auth_session(expires_at, del_flag);

CREATE TABLE IF NOT EXISTS agt_event_outbox (
 event_id BIGINT PRIMARY KEY,
 aggregate_id BIGINT NOT NULL,
 event_type VARCHAR(64) NOT NULL,
 tenant_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL DEFAULT 0,
 payload CLOB NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'NEW',
 retry_count INT NOT NULL DEFAULT 0,
 next_retry_time TIMESTAMP(3) NOT NULL,
 published_time TIMESTAMP(3),
 create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 del_flag INT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_event_outbox_dispatch ON agt_event_outbox(state, next_retry_time, del_flag);
CREATE INDEX IF NOT EXISTS idx_event_outbox_aggregate ON agt_event_outbox(aggregate_id, event_type);

CREATE TABLE IF NOT EXISTS agt_event_consumed (
 event_id BIGINT NOT NULL,
 consumer VARCHAR(64) NOT NULL,
 tenant_id BIGINT NOT NULL,
 consume_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY (event_id, consumer)
);
CREATE INDEX IF NOT EXISTS idx_event_consumed_tenant ON agt_event_consumed(tenant_id, consume_time);
