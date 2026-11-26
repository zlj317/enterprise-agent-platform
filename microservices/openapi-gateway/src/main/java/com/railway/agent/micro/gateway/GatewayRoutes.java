package com.railway.agent.micro.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按资源所有权和领域路径分流，浏览器仍使用原有 /api/v1 契约。 */
@Configuration
public class GatewayRoutes {
    /** Spring 环境用于在构造路由前解析服务地址，避免把占位符直接交给 URI 解析器。 */
    private final Environment environment;
    /** 资源键到所属服务的映射；顺序稳定，便于生成可追踪的路由 ID。 */
    private static final Map<String, String> RESOURCES = new LinkedHashMap<>();

    /** 注入部署环境，使路由目标完全来自 app.services.* 配置。 */
    public GatewayRoutes(Environment environment) {
        this.environment = environment;
    }

    static {
        List.of("tenants", "orgs", "depts", "users", "groups", "roles", "data-scopes",
                "approvals", "approval-nodes", "oauth-clients", "dicts", "tool-grants").forEach(name -> RESOURCES.put(name, "iam-service"));
        List.of("quotas", "token-usage", "bills", "export-logs", "changes", "webhooks",
                "lifecycle-policies", "dr-plans", "archive-logs").forEach(name -> RESOURCES.put(name, "resource-quota"));
        List.of("apps", "app-tools", "messages", "app-versions", "sessions", "runs", "memories",
                "prompt-templates", "prompt-versions", "prompt-fragments", "prompt-experiments",
                "eval-cases", "eval-runs", "eval-results").forEach(name -> RESOURCES.put(name, "agent-core"));
        List.of("mcp-servers", "tools", "tool-logs").forEach(name -> RESOURCES.put(name, "mcp-bus"));
        List.of("datasets", "documents", "chunks", "workflow-tasks").forEach(name -> RESOURCES.put(name, "rag-service"));
        List.of("models", "model-routes").forEach(name -> RESOURCES.put(name, "model-gateway"));
        List.of("risk-rules", "risk-hits", "compliance-items").forEach(name -> RESOURCES.put(name, "audit-security"));
    }

    /**
     * 构造通用资源路由和领域 API 路由，保持浏览器侧的 /api/v1 路径不变。
     *
     * <p>服务地址必须在启动前完整配置；缺失时快速失败，避免网关带病启动并把请求路由到
     * 未定义目标。所有 URI 都在这里解析完成，不依赖 RouteLocator 的占位符替换行为。</p>
     */
    @Bean
    public RouteLocator microserviceRoutes(RouteLocatorBuilder builder) {
        var routes = builder.routes();
        // 通用资源接口按资源键分流到唯一所有者，避免多个服务注册相同路径造成路由冲突。
        for (Map.Entry<String, String> resource : RESOURCES.entrySet()) {
            routes = routes.route("resource-" + resource.getKey(),
                    r -> r.path("/api/v1/resources/" + resource.getKey(),
                            "/api/v1/resources/" + resource.getKey() + "/**")
                            .uri(serviceUrl(resource.getValue())));
        }
        // 领域接口沿用原单体契约，由网关按业务前缀转发到对应微服务。
        routes = routes.route("iam-auth", r -> r.path("/api/v1/auth/**").uri(serviceUrl("iam-service")));
        routes = routes.route("iam-approvals", r -> r.path("/api/v1/governance/approvals/**").uri(serviceUrl("iam-service")));
        routes = routes.route("audit", r -> r.path("/api/v1/governance/audit/**", "/api/v1/governance/risk-rules/**", "/api/v1/governance/reports/**").uri(serviceUrl("audit-security")));
        routes = routes.route("quota", r -> r.path("/api/v1/governance/quota", "/api/v1/governance/usage", "/api/v1/governance/bills/**", "/api/v1/governance/lifecycle/**", "/api/v1/governance/dr/**", "/api/v1/governance/webhooks/**").uri(serviceUrl("resource-quota")));
        routes = routes.route("models", r -> r.path("/api/v1/governance/models/**").uri(serviceUrl("model-gateway")));
        routes = routes.route("tools", r -> r.path("/api/v1/governance/tools/**", "/api/v1/governance/mcp/**").uri(serviceUrl("mcp-bus")));
        routes = routes.route("rag", r -> r.path("/api/v1/kb/**", "/api/v1/files/**", "/api/v1/workflows/**").uri(serviceUrl("rag-service")));
        routes = routes.route("agent", r -> r.path("/api/v1/agent/**", "/api/v1/runs/**", "/api/v1/evaluations/**", "/api/v1/memory/**", "/api/v1/prompts/**", "/api/v1/dashboard/**").uri(serviceUrl("agent-core")));
        return routes.build();
    }

    /** 读取必填服务地址；空值直接阻断启动，防止生成非法 URI 或隐式使用错误默认值。 */
    private String serviceUrl(String service) {
        String url = environment.getProperty("app.services." + service);
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("Missing required gateway route configuration: app.services." + service);
        }
        return url.trim();
    }
}
