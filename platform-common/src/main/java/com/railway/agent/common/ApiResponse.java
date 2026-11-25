package com.railway.agent.common;

import java.time.Instant;

/**
 * 所有 HTTP JSON 接口共用的响应信封。
 *
 * <p>Service 和 Repository 不构造该对象；只有 Controller 或过滤器在 HTTP 边界封装，
 * 从而避免业务层依赖传输细节。大整数 ID 的精确序列化由共享 JacksonConfig 负责。</p>
 *
 * @param code 成功为 0，失败为与 HTTP 状态一致的数字错误码
 * @param message 面向调用方的结果说明
 * @param data 业务数据；失败或无返回体时为 null
 * @param traceId 当前请求或工作线程的追踪标识
 * @param timestamp 服务端生成响应的时间
 */
public record ApiResponse<T>(int code, String message, T data, String traceId, Instant timestamp) {
    /** 使用当前 traceId 创建标准成功响应。 */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "success", data, TraceContext.current(), Instant.now());
    }

    /** 创建带业务说明的成功响应，例如删除完成或幂等命中。 */
    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>(0, message, data, TraceContext.current(), Instant.now());
    }

    /** 创建标准失败响应；异常处理器同时设置对应 HTTP 状态码。 */
    public static ApiResponse<Void> fail(int code, String message) {
        return new ApiResponse<>(code, message, null, TraceContext.current(), Instant.now());
    }
}
