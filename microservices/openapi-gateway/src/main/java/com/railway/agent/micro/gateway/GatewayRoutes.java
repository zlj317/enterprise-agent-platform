package com.railway.agent.micro.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按资源所有权和领域路径分流，浏览器仍使用原有 /api/v1 契约。 */
@Configuration
public class GatewayRoutes {
    private static final Map<String, String> RESOURCES = new LinkedHashMap<>();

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

    @Bean
    public RouteLocator microserviceRoutes(RouteLocatorBuilder builder) {
        var routes = builder.routes();
        for (Map.Entry<String, String> resource : RESOURCES.entrySet()) {
            routes = routes.route("resource-" + resource.getKey(),
                    r -> r.path("/api/v1/resources/" + resource.getKey(),
                            "/api/v1/resources/" + resource.getKey() + "/**")
                            .uri("${app.services." + resource.getValue() + "}"));
        }
        routes = routes.route("iam-auth", r -> r.path("/api/v1/auth/**").uri("${app.services.iam-service}"));
        routes = routes.route("iam-approvals", r -> r.path("/api/v1/governance/approvals/**").uri("${app.services.iam-service}"));
        routes = routes.route("audit", r -> r.path("/api/v1/governance/audit/**", "/api/v1/governance/risk-rules/**", "/api/v1/governance/reports/**").uri("${app.services.audit-security}"));
        routes = routes.route("quota", r -> r.path("/api/v1/governance/quota", "/api/v1/governance/usage", "/api/v1/governance/bills/**", "/api/v1/governance/lifecycle/**", "/api/v1/governance/dr/**", "/api/v1/governance/webhooks/**").uri("${app.services.resource-quota}"));
        routes = routes.route("models", r -> r.path("/api/v1/governance/models/**").uri("${app.services.model-gateway}"));
        routes = routes.route("tools", r -> r.path("/api/v1/governance/tools/**", "/api/v1/governance/mcp/**").uri("${app.services.mcp-bus}"));
        routes = routes.route("rag", r -> r.path("/api/v1/kb/**", "/api/v1/files/**", "/api/v1/workflows/**").uri("${app.services.rag-service}"));
        routes = routes.route("agent", r -> r.path("/api/v1/agent/**", "/api/v1/runs/**", "/api/v1/evaluations/**", "/api/v1/memory/**", "/api/v1/prompts/**", "/api/v1/dashboard/**").uri("${app.services.agent-core}"));
        return routes.build();
    }
}
