package com.railway.agent.micro.iam;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthOperations;
import com.railway.agent.security.AuthUser;
import org.springframework.stereotype.Service;

import java.util.Map;

/** 网关身份解析和内部 IAM 指标服务。 */
@Service
public class InternalAuthService {
    /** 持久会话解析能力。 */
    private final AuthOperations authService;
    /** 指标和工具授权数据访问。 */
    private final IamMetricsRepository repository;

    /** 注入身份服务和数据访问层。 */
    public InternalAuthService(AuthOperations authService, IamMetricsRepository repository) {
        this.authService = authService;
        this.repository = repository;
    }

    /** 根据持久会话令牌解析系统身份。 */
    public AuthUser resolve(String token) {
        if (token == null || token.isBlank()) {
            throw ApiException.badRequest("token is required");
        }
        return authService.resolve(token);
    }

    /** 返回签名身份所属租户的 IAM 指标。 */
    public Map<String, Object> metrics(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "IAM");
        return Map.of("activeUsers", repository.activeUsers(user.tenantId()),
                "pendingApprovals", repository.pendingApprovals(user.tenantId()));
    }

    /** 检查当前签名身份对指定工具的临时授权。 */
    public boolean toolGrant(AuthUser user, String toolCode) {
        if (toolCode == null || toolCode.isBlank()) {
            throw ApiException.badRequest("toolCode is required");
        }
        return repository.hasActiveToolGrant(user.tenantId(), user.userId(), toolCode);
    }
}
