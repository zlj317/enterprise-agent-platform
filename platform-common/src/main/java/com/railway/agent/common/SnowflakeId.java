package com.railway.agent.common;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/** Snowflake 风格 ID：相对时间戳 + 10 位实例编号 + 12 位毫秒序列号。 */
public final class SnowflakeId {
    /** 自定义纪元为 2024-01-01 UTC，使 ID 保持较小的正数区间。 */
    private static final long EPOCH = 1704067200000L;
    /** 实例编号占用 10 位，集群部署时必须通过 INSTANCE_ID 保证唯一。 */
    private static final long WORKER_BITS = 10L;
    /** 单毫秒序列号占用 12 位，最多生成 4096 个 ID。 */
    private static final long SEQUENCE_BITS = 12L;
    /** 序列号最大值。 */
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;
    /** 原子序列计数器；next() 同时通过 synchronized 协调时间戳。 */
    private static final AtomicLong SEQUENCE = new AtomicLong(0);
    /** 上次生成 ID 的毫秒时间，用于容忍轻微时钟回拨。 */
    private static volatile long lastTimestamp = -1L;
    /** 从环境变量读取实例编号，并限制在 10 位范围内。 */
    private static final long WORKER_ID = Long.parseLong(System.getenv().getOrDefault("INSTANCE_ID", "1")) & ((1L << WORKER_BITS) - 1);

    /** 工具类不允许实例化。 */
    private SnowflakeId() {
    }

    /** 生成进程内下一个唯一 ID，并容忍毫秒级时钟回拨。 */
    public static synchronized long next() {
        long timestamp = Instant.now().toEpochMilli();
        if (timestamp < lastTimestamp) {
            // 时钟回拨时沿用上一时间戳，避免生成比上次更旧的 ID。
            timestamp = lastTimestamp;
        }
        if (timestamp == lastTimestamp) {
            long seq = SEQUENCE.incrementAndGet();
            if (seq > MAX_SEQUENCE) {
                // 当前毫秒序列耗尽后等待真实时间进入下一毫秒。
                timestamp = nextMillis();
                SEQUENCE.set(0);
            }
        } else {
            SEQUENCE.set(0);
        }
        lastTimestamp = timestamp;
        // 位布局：[相对时间戳][实例编号][毫秒序列号]。
        return ((timestamp - EPOCH) << (WORKER_BITS + SEQUENCE_BITS)) | (WORKER_ID << SEQUENCE_BITS) | SEQUENCE.get();
    }

    /** 自旋等待系统时钟超过上次生成 ID 的时间戳。 */
    private static long nextMillis() {
        long timestamp = Instant.now().toEpochMilli();
        while (timestamp <= lastTimestamp) {
            timestamp = Instant.now().toEpochMilli();
        }
        return timestamp;
    }
}
