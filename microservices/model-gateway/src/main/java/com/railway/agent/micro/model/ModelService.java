package com.railway.agent.micro.model;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import com.railway.agent.service.ModelGatewayService;
import org.springframework.stereotype.Service;

import java.util.Map;

/** 模型生成、成本计算和连通性测试的应用服务。 */
@Service
public class ModelService {
    /** 模型供应网关能力。 */
    private final ModelGatewayService models;
    /** 模型配置数据访问。 */
    private final ModelRepository repository;
    /** 公共模型管理动作授权。 */
    private final PermissionService permissions;

    /** 注入领域协作者。 */
    public ModelService(ModelGatewayService models, ModelRepository repository, PermissionService permissions) {
        this.models = models;
        this.repository = repository;
        this.permissions = permissions;
    }

    /** 从应用快照读取租户并校验后执行模型生成。 */
    public ModelGatewayService.Generation generate(AuthUser user, Map<String, Object> app, String question,
                                                    String context, boolean simulateFailure) {
        Object tenant = app == null ? null : app.get("tenant_id");
        if (!(tenant instanceof Number number)) {
            throw ApiException.badRequest("app.tenant_id is required");
        }
        TenantGuard.requireSameTenant(user, number.longValue(), "Model");
        return models.generate(app, question, context, simulateFailure);
    }

    /** 校验租户并基于模型配置计算精确成本。 */
    public double cost(AuthUser user, long tenantId, String modelCode, int promptTokens, int completionTokens) {
        TenantGuard.requireSameTenant(user, tenantId, "Model");
        Map<String, Object> model = repository.findByCode(user.tenantId(), modelCode);
        if (model == null) {
            throw ApiException.notFound("Model configuration not found");
        }
        return models.cost(model, promptTokens, completionTokens);
    }

    /** 校验模型管理权限后执行连通性测试。 */
    public Map<String, Object> test(AuthUser user, long modelId, String prompt) {
        permissions.require(user, "model:manage");
        return models.test(modelId, user.tenantId(), prompt == null ? "请回复连接正常" : prompt);
    }
}
