package com.railway.agent.common;

/**
 * 平台内所有可预期业务异常的唯一基类。
 *
 * <p>HTTP 状态码同时作为响应 code，保证 Controller、Service、Repository 和内部调用
 * 使用同一套错误语义。message 只允许包含对调用方安全的信息，禁止携带密钥、SQL 或堆栈。</p>
 */
public class ApiException extends RuntimeException {
    /** 与 HTTP 状态码一致的应用错误码。 */
    private final int code;

    /** 创建显式业务异常；通用框架错误应优先使用下方静态工厂。 */
    public ApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    /** 保留原始异常链，便于服务端排查，同时不改变对外错误码。 */
    public ApiException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** 400：请求格式、参数取值或资源状态输入非法。 */
    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    /** 401：认证缺失、失效或内部签名不合法。 */
    public static ApiException unauthorized(String message) {
        return new ApiException(401, message);
    }

    /** 403：已经认证，但权限、租户或只读策略不允许当前操作。 */
    public static ApiException forbidden(String message) {
        return new ApiException(403, message);
    }

    /** 404：资源不存在、不属于当前租户或已经软删除。 */
    public static ApiException notFound(String message) {
        return new ApiException(404, message);
    }

    /** 409：请求与资源当前生命周期或并发状态冲突。 */
    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }

    /** 408：运行或外部调用超过绝对截止时间。 */
    public static ApiException timeout(String message) {
        return new ApiException(408, message);
    }

    /** 429：超出配额、QPS、并发或登录失败阈值。 */
    public static ApiException tooMany(String message) {
        return new ApiException(429, message);
    }

    /** 500：服务内部状态损坏或不可恢复处理失败。 */
    public static ApiException internal(String message) {
        return new ApiException(500, message);
    }

    /** 502：网关或领域服务无法获得有效的下游响应。 */
    public static ApiException badGateway(String message) {
        return new ApiException(502, message);
    }

    /** 503：依赖暂时不可用，调用方可以安全重试。 */
    public static ApiException serviceUnavailable(String message) {
        return new ApiException(503, message);
    }

    /** 返回统一异常处理器和内部客户端使用的数字错误码。 */
    public int getCode() {
        return code;
    }
}
