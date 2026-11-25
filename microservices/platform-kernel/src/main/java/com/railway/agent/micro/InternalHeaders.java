package com.railway.agent.micro;

/** 网关和服务间调用使用的固定身份头名称。 */
public final class InternalHeaders {
    public static final String TIMESTAMP = "X-Internal-Timestamp";
    public static final String NONCE = "X-Internal-Nonce";
    public static final String SIGNATURE = "X-Internal-Signature";
    public static final String USER_ID = "X-User-Id";
    public static final String TENANT_ID = "X-Tenant-Id";
    public static final String USERNAME = "X-Username";
    public static final String DISPLAY_NAME = "X-Display-Name";
    public static final String ROLE_CODES = "X-Role-Codes";
    public static final String PERMISSIONS = "X-Permissions";
    public static final String USER_EXPIRES = "X-User-Expires";
    public static final String TRACE_ID = "X-Trace-Id";
    public static final java.util.List<String> IDENTITY = java.util.List.of(
            TIMESTAMP, NONCE, SIGNATURE, USER_ID, TENANT_ID, USERNAME, DISPLAY_NAME,
            ROLE_CODES, PERMISSIONS, USER_EXPIRES);

    private InternalHeaders() {
    }
}
