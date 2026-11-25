package com.railway.agent.common;

/**
 * 写接口幂等键的公共校验。
 *
 * <p>只负责请求契约校验，具体重放范围仍由业务 Service 组合用户、资源和操作标识。</p>
 */
public final class IdempotencyKeys {
    /** 工具类不允许实例化。 */
    private IdempotencyKeys() {
    }

    /** 拒绝缺失或空白幂等键，防止无界重放和意外重复写入。 */
    public static String require(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("Idempotency-Key header is required");
        }
        return key;
    }
}
