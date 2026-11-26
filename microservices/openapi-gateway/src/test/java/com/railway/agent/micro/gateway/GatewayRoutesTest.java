package com.railway.agent.micro.gateway;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webflux.autoconfigure.WebFluxProperties;
import org.springframework.cloud.gateway.handler.predicate.PathRoutePredicateFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 网关路由所有权、服务地址和必填配置边界的契约测试。 */
class GatewayRoutesTest {
    /** 路由构造器只需要最小 Spring 上下文，无需启动 WebFlux 或连接下游服务。 */
    private final GenericApplicationContext context = new GenericApplicationContext();
    private final MockEnvironment environment = new MockEnvironment();

    /** 初始化上下文与稳定的测试服务地址，避免依赖本机端口和运行中的微服务。 */
    GatewayRoutesTest() {
        // 路由 DSL 在构建阶段从容器解析路径谓词工厂，测试上下文需显式注册该最小依赖。
        context.registerBean(PathRoutePredicateFactory.class,
                () -> new PathRoutePredicateFactory(new WebFluxProperties()));
        context.refresh();
        environment.withProperty("app.services.iam-service", "http://iam:9011");
        environment.withProperty("app.services.agent-core", "http://agent:9012");
        environment.withProperty("app.services.mcp-bus", "http://mcp:9013");
        environment.withProperty("app.services.rag-service", "http://rag:9014");
        environment.withProperty("app.services.model-gateway", "http://model:9015");
        environment.withProperty("app.services.audit-security", "http://audit:9016");
        environment.withProperty("app.services.resource-quota", "http://quota:9017");
        environment.withProperty("app.services.job-scheduler", "http://scheduler:9018");
    }

    /** 释放测试上下文，避免重复运行路由测试时遗留 Bean 资源。 */
    @AfterEach
    void closeContext() {
        context.close();
    }

    /** 所有通用资源与领域 API 必须路由到唯一所有者，且 URI 已完成配置解析。 */
    @Test
    void routesEveryResourceAndDomainPathToItsOwner() {
        RouteLocator locator = new GatewayRoutes(environment)
                .microserviceRoutes(new RouteLocatorBuilder(context));
        List<Route> routes = locator.getRoutes().collectList().block(Duration.ofSeconds(5));

        assertThat(routes).isNotNull().hasSize(55);
        assertThat(routes).allSatisfy(route -> assertThat(route.getId()).isNotBlank());
        Map<String, String> actual = routes.stream().collect(Collectors.toMap(
                Route::getId, route -> route.getUri().toString()));
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expectedRoutes());
    }

    /** 必需服务地址为空时必须在启动阶段失败，避免生成不可用路由。 */
    @Test
    void failsFastWhenRequiredServiceAddressIsMissing() {
        environment.withProperty("app.services.agent-core", "");
        RouteLocatorBuilder builder = new RouteLocatorBuilder(context);

        assertThatThrownBy(() -> new GatewayRoutes(environment).microserviceRoutes(builder))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Missing required gateway route configuration: app.services.agent-core");
    }

    /** 构造完整期望路由表；测试独立声明所有权，可发现生产路由映射被意外改写。 */
    private Map<String, String> expectedRoutes() {
        Map<String, String> owners = new LinkedHashMap<>();
        List.of("tenants", "orgs", "depts", "users", "groups", "roles", "data-scopes",
                "approvals", "approval-nodes", "oauth-clients", "dicts", "tool-grants")
                .forEach(name -> owners.put("resource-" + name, "http://iam:9011"));
        List.of("quotas", "token-usage", "bills", "export-logs", "changes", "webhooks",
                "lifecycle-policies", "dr-plans", "archive-logs")
                .forEach(name -> owners.put("resource-" + name, "http://quota:9017"));
        List.of("apps", "app-tools", "messages", "app-versions", "sessions", "runs", "memories",
                "prompt-templates", "prompt-versions", "prompt-fragments", "prompt-experiments",
                "eval-cases", "eval-runs", "eval-results")
                .forEach(name -> owners.put("resource-" + name, "http://agent:9012"));
        List.of("mcp-servers", "tools", "tool-logs")
                .forEach(name -> owners.put("resource-" + name, "http://mcp:9013"));
        List.of("datasets", "documents", "chunks", "workflow-tasks")
                .forEach(name -> owners.put("resource-" + name, "http://rag:9014"));
        List.of("models", "model-routes")
                .forEach(name -> owners.put("resource-" + name, "http://model:9015"));
        List.of("risk-rules", "risk-hits", "compliance-items")
                .forEach(name -> owners.put("resource-" + name, "http://audit:9016"));
        owners.put("iam-auth", "http://iam:9011");
        owners.put("iam-approvals", "http://iam:9011");
        owners.put("audit", "http://audit:9016");
        owners.put("quota", "http://quota:9017");
        owners.put("models", "http://model:9015");
        owners.put("tools", "http://mcp:9013");
        owners.put("rag", "http://rag:9014");
        owners.put("agent", "http://agent:9012");
        return owners;
    }
}
