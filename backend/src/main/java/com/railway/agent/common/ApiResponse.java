package com.railway.agent.common;

import java.time.Instant;

/**
 * 所有 HTTP 控制器统一使用的 API 响应封装。
 * @param code 成功为 0，非 0 表示应用层失败。
 * @param message 面向调用方的结果说明。
 * @param data 响应数据，失败时通常为 null。
 * @param traceId 用于日志关联和问题排查的追踪标识。
 * @param timestamp 服务端生成响应的时间。
 */
public record ApiResponse<T>(int code, String message, T data, String traceId, Instant timestamp) {
    /** 使用当前请求或工作线程的 traceId 创建成功响应。 */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "success", data, TraceContext.current(), Instant.now());
    }

    /** 创建带自定义说明信息的成功响应。 */
    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>(0, message, data, TraceContext.current(), Instant.now());
    }

    /** 创建失败响应；异常处理器会同时设置对应的 HTTP 状态码。 */
    public static ApiResponse<Void> fail(int code, String message) {
        return new ApiResponse<>(code, message, null, TraceContext.current(), Instant.now());
    }
}
