package com.railway.agent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 单体版与微服务版共用的异步执行基础设施。
 *
 * <p>SSE 流式响应、知识文档解析和离线评测共用同一个有界线程池，避免各领域自行创建线程
 * 导致资源失控。队列满时采用快速失败策略，让调用方明确感知过载，而不是无限排队耗尽内存。</p>
 */
@Configuration
public class AsyncConfig {

    /**
     * 创建共享有界线程池，并在 Spring 容器关闭时优雅释放线程。
     *
     * <p>核心线程数、最大线程数、队列容量和空闲回收时间均由部署配置注入；非法配置在
     * 启动阶段直接失败，防止运行期出现线程池参数异常。默认值沿用原单体版容量。</p>
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService platformExecutor(
            @Value("${app.executor.core-pool-size:16}") int corePoolSize,
            @Value("${app.executor.max-pool-size:64}") int maxPoolSize,
            @Value("${app.executor.queue-capacity:200}") int queueCapacity,
            @Value("${app.executor.keep-alive-seconds:60}") long keepAliveSeconds) {
        // 线程数必须为正整数，且最大线程数不能小于核心线程数，否则 ThreadPoolExecutor 会拒绝构造。
        if (corePoolSize < 1 || maxPoolSize < corePoolSize) {
            throw new IllegalArgumentException(
                    "app.executor.core-pool-size must be positive and max-pool-size must be greater than or equal to it");
        }
        // 有界队列是内存保护边界；容量为零或负数会在构造时失败，因此提前给出可读错误。
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("app.executor.queue-capacity must be positive");
        }
        // 空闲回收时间允许为零以支持立即回收，但负值会破坏线程池参数语义。
        if (keepAliveSeconds < 0) {
            throw new IllegalArgumentException("app.executor.keep-alive-seconds must not be negative");
        }
        // AbortPolicy 在队列满且线程数达到上限时直接拒绝任务，避免无界等待和请求线程长期占用。
        return new ThreadPoolExecutor(corePoolSize, maxPoolSize, keepAliveSeconds, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity), new ThreadPoolExecutor.AbortPolicy());
    }
}
