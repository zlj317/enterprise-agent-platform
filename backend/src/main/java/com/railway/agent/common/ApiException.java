package com.railway.agent.common;

/**
 * 可预期的接口层业务异常。
 * GlobalExceptionHandler 会将数字状态码同时映射到 HTTP 状态和 {code,message,data} 响应结构。
 */
public class ApiException extends RuntimeException {
    /** 与 HTTP 状态码一致的应用错误码。 */
    private final int code;

    /** 创建异常；message 必须对调用方安全，不得包含密钥或堆栈信息。 */
    public ApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    /** 400：请求格式错误、状态参数非法或校验失败。 */
    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    /** 401：认证信息缺失、无效或已过期。 */
    public static ApiException unauthorized(String message) {
        return new ApiException(401, message);
    }

    /** 403：调用方已认证，但缺少功能权限或资源访问权限。 */
    public static ApiException forbidden(String message) {
        return new ApiException(403, message);
    }

    /** 404：租户资源不存在或已被软删除。 */
    public static ApiException notFound(String message) {
        return new ApiException(404, message);
    }

    /** 409：请求与资源当前生命周期状态冲突。 */
    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }

    /** 429：超出配额、并发、QPS 或限流阈值。 */
    public static ApiException tooMany(String message) {
        return new ApiException(429, message);
    }

    /** 返回供异常处理器和重试决策使用的错误码。 */
    public int getCode() {
        return code;
    }
}
