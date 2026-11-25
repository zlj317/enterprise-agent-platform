package com.railway.agent.common;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内按秒窗口工作的 QPS 限流器。
 *
 * <p>适用于单实例内部配额预检；多实例部署仍由数据库或网关承担最终限额。
 * 过期窗口会随访问清理，避免长期运行后 Map 无限增长。</p>
 */
@Component
public class QpsLimiter {
    /** 当前秒各租户/用户窗口的计数。 */
    private final Map<String, Integer> windows = new ConcurrentHashMap<>();

    /** 返回本次请求是否仍在调用方给定的每秒限额内。 */
    public boolean tryAcquire(long tenantId, long userId, int limit) {
        int safeLimit = Math.max(limit, 1);
        long second = System.currentTimeMillis() / 1000;
        String key = second + ":" + tenantId + ":" + userId;
        int count = windows.merge(key, 1, Integer::sum);
        windows.keySet().removeIf(value -> !value.startsWith(second + ":"));
        return count <= safeLimit;
    }
}
