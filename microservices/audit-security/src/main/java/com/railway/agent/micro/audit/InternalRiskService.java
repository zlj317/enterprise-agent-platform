package com.railway.agent.micro.audit;

import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.RiskService;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Agent 运行时风控检查与内部指标服务。 */
@Service
public class InternalRiskService {
    /** 风控规则执行能力。 */
    private final RiskService risk;
    /** 风控命中指标数据访问。 */
    private final RiskMetricsRepository repository;

    /** 注入风控服务和数据访问层。 */
    public InternalRiskService(RiskService risk, RiskMetricsRepository repository) {
        this.risk = risk;
        this.repository = repository;
    }

    /** 校验租户后执行输入或输出风控检查。 */
    public RiskService.Decision inspect(AuthUser user, long tenantId, String direction,
                                        String content, Long runId) {
        TenantGuard.requireSameTenant(user, tenantId, "Risk");
        return risk.inspect(user, direction, content, runId);
    }

    /** 返回当前租户的风控命中数。 */
    public Map<String, Object> metrics(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Risk");
        return Map.of("riskHits", repository.countHits(user.tenantId()));
    }
}
