package com.railway.agent.micro.model;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.ModelGatewayService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** 模型生成、成本计算和连通性测试的公共及内部接口。 */
@RestController
public class ModelController {
    /** 模型应用服务。 */
    private final ModelService service;

    /** 注入应用服务。 */
    public ModelController(ModelService service) {
        this.service = service;
    }

    @PostMapping("/internal/models/generate")
    public ApiResponse<ModelGatewayService.Generation> generate(@AuthenticationPrincipal AuthUser user, @RequestBody GenerateRequest request) {
        return ApiResponse.ok(service.generate(user, request.app(), request.question(),
                request.context(), request.simulateFailure()));
    }

    @PostMapping("/internal/models/cost")
    public ApiResponse<Double> cost(@AuthenticationPrincipal AuthUser user, @RequestBody CostRequest request) {
        return ApiResponse.ok(service.cost(user, request.tenantId(), request.modelCode(),
                request.promptTokens(), request.completionTokens()));
    }

    @PostMapping("/api/v1/governance/models/{modelId}/test")
    public ApiResponse<Map<String, Object>> test(@AuthenticationPrincipal AuthUser user, @PathVariable long modelId, @RequestBody TestRequest request) {
        return ApiResponse.ok(service.test(user, modelId, request.prompt()));
    }

    public record GenerateRequest(Map<String, Object> app, String question, String context, boolean simulateFailure) {}
    public record CostRequest(long tenantId, String modelCode, int promptTokens, int completionTokens) {}
    public record TestRequest(String prompt) {}

    @Component
    public static class ModelResourceRegistry implements ResourceRegistry {
        @Override public String serviceName() { return "model-gateway"; }
        @Override public Map<String, ResourceSpec> resources() {
            Map<String, ResourceSpec> specs = new LinkedHashMap<>();
            specs.put("models", new ResourceSpec("agt_model_config", "model_id", "model:manage", "model:manage"));
            specs.put("model-routes", new ResourceSpec("agt_model_route", "route_id", "model:manage", "model:manage"));
            return specs;
        }
    }
}
