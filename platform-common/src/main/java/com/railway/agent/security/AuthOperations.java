package com.railway.agent.security;

import java.util.List;
import java.util.Map;
import java.time.Instant;

/** 认证能力的跨部署稳定契约；会话存储由单体或 IAM 实现自行选择。 */
public interface AuthOperations {
    /** 用户名密码登录入参。 */
    record LoginRequest(String username, String password, Long tenantId, String tenantCode) {}
    /** 演示 SSO 入参。 */
    record SsoRequest(Long tenantId, String code, String name) {}
    /** 不透明 Token、身份和可见租户。 */
    record LoginResult(String token, AuthUser user, List<Map<String, Object>> tenants) {}
    /** OAuth 客户端凭据响应。 */
    record OAuthTokenResponse(String accessToken, String tokenType, long expiresIn, AuthUser user) {}

    /** 返回启用租户。 */
    List<Map<String, Object>> tenants();
    /** 密码登录。 */
    LoginResult login(LoginRequest request);
    /** 演示 SSO 登录。 */
    LoginResult sso(SsoRequest request);
    /** 客户端凭据换取 Token。 */
    OAuthTokenResponse clientToken(Long tenantId, String clientCode, String clientSecret);
    /** 解析不透明 Token。 */
    AuthUser resolve(String token);
    /** 注销 Token。 */
    void logout(String token);
    /** 返回菜单和动作权限元数据。 */
    List<Map<String, Object>> permissions(AuthUser user);
    /** 从数据库用户行构建认证身份。 */
    AuthUser buildUser(Map<String, Object> row, Instant expiresAt);
}
