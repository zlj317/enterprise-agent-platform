package com.railway.agent.micro.scheduler;

import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import org.springframework.stereotype.Service;

import java.util.Map;

/** 调度指标应用服务，负责内部租户边界校验。 */
@Service
public class SchedulerService {
    /** 发件箱指标数据访问。 */
    private final SchedulerRepository repository;

    /** 注入数据访问层。 */
    public SchedulerService(SchedulerRepository repository) {
        this.repository = repository;
    }

    /** 返回签名身份所属租户的发件箱指标。 */
    public Map<String, Object> metrics(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "Scheduler");
        return repository.metrics(user.tenantId());
    }
}
