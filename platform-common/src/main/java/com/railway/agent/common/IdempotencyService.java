package com.railway.agent.common;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** 对携带 Idempotency-Key 的写操作提供进程内响应缓存。 */
@Service
public class IdempotencyService {
    /** 缓存项同时保存响应值和绝对过期时间。 */
    private record Entry(Object value, long expiresAt) {}
    /** Map 的单个操作线程安全，但完整执行流程仍不是分布式原子操作。 */
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    /** 缓存有效期，由 app.idempotency.ttl-hours 配置。 */
    private final long ttlMillis;

    /** 供单元测试使用的默认构造器；默认缓存 24 小时。 */
    public IdempotencyService() {
        this(24);
    }

    /** 注入可配置的幂等缓存有效期。 */
    @Autowired
    public IdempotencyService(@Value("${app.idempotency.ttl-hours:24}") long ttlHours) {
        if (ttlHours < 1) {
            throw new IllegalArgumentException("app.idempotency.ttl-hours must be positive");
        }
        this.ttlMillis = Duration.ofHours(ttlHours).toMillis();
    }

    /** 命中有效缓存时直接返回，否则执行操作并缓存成功结果。 */
    public <T> T execute(String key, Supplier<T> operation) {
        if (key == null || key.isBlank()) {
            // 仅允许显式选择退出幂等保护的内部调用方省略 key。
            return operation.get();
        }
        long now = System.currentTimeMillis();
        Entry existing = entries.get(key);
        if (existing != null && existing.expiresAt() > now) {
            @SuppressWarnings("unchecked")
            T value = (T) existing.value();
            return value;
        }
        T value = operation.get();
        // 只缓存成功完成的操作；异常继续抛出且不留下结果。
        entries.put(key, new Entry(value, now + ttlMillis));
        entries.keySet().removeIf(k -> {
            // 机会式清理过期项，避免基线版本额外引入定时任务。
            Entry entry = entries.get(k);
            return entry != null && entry.expiresAt() <= now;
        });
        return value;
    }
}
