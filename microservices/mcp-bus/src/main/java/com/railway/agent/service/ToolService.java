package com.railway.agent.service;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.SnowflakeId;
import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 受治理的 MCP 工具边界；临时授权通过签名 IAM API 校验，不跨服务读取授权表。 */
@Service
public class ToolService {
    public record ToolResult(boolean success, Object output, long costMs, int retries, boolean idempotentHit, String errorCode) {}
    private record RateWindow(long second, AtomicInteger count) {}
    private record Circuit(int failures, long openedAt) {}

    private final JdbcTemplate jdbc;
    private final PermissionService permissions;
    private final SignedInternalClient internal;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final boolean demoMode;
    /** 健康检查请求超时。 */
    private final Duration healthTimeout;
    /** 单次工具调用最大尝试次数，包含首次调用。 */
    private final int maxAttempts;
    /** 指数退避的基准毫秒数。 */
    private final long retryBaseMs;
    /** 单次重试等待上限，防止调用线程被过长的退避间隔占用。 */
    private final long retryMaxMs;
    /** 连续失败多少次后打开熔断器。 */
    private final int circuitFailureThreshold;
    private final Map<String, Object> idempotency = new ConcurrentHashMap<>();
    private final Map<String, RateWindow> rates = new ConcurrentHashMap<>();
    private final Map<String, Circuit> circuits = new ConcurrentHashMap<>();

    public ToolService(JdbcTemplate jdbc, PermissionService permissions, SignedInternalClient internal,
                       ObjectMapper objectMapper, @Value("${app.demo-mode:true}") boolean demoMode,
                       @Value("${app.http.connect-timeout-ms:2000}") int connectTimeoutMs,
                       @Value("${app.http.tool-health-timeout-ms:3000}") long healthTimeoutMs,
                       @Value("${app.tool.max-attempts:3}") int maxAttempts,
                       @Value("${app.tool.retry-base-ms:100}") long retryBaseMs,
                       @Value("${app.tool.retry-max-ms:5000}") long retryMaxMs,
                       @Value("${app.tool.circuit-failure-threshold:3}") int circuitFailureThreshold) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.internal = internal;
        this.objectMapper = objectMapper;
        this.demoMode = demoMode;
        this.healthTimeout = Duration.ofMillis(Math.max(1, healthTimeoutMs));
        this.maxAttempts = Math.max(1, maxAttempts);
        this.retryBaseMs = Math.max(1, retryBaseMs);
        this.retryMaxMs = Math.max(this.retryBaseMs, retryMaxMs);
        this.circuitFailureThreshold = Math.max(1, circuitFailureThreshold);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1, connectTimeoutMs))).build();
    }

    public Map<String, Object> tool(String code, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_tool WHERE tool_code=? AND tenant_id=? AND del_flag=0", code, tenantId);
        if (rows.isEmpty()) throw ApiException.notFound("Tool not found");
        return rows.get(0);
    }

    /** 授权、校验并以有界重试和审计日志调用一个工具。 */
    public ToolResult invoke(AuthUser user, String code, Map<String, Object> args, Long runId, Long appId) {
        Map<String, Object> tool = tool(code, user.tenantId());
        String status = String.valueOf(tool.get("status"));
        if (!"APPROVED".equals(status) && !"ONLINE".equals(status)) {
            throw ApiException.forbidden("Tool is not approved for use");
        }
        if (!"HEALTHY".equals(tool.get("health_status")) || "OPEN".equals(tool.get("circuit_state"))) {
            throw new ApiException(503, "Tool is temporarily unavailable");
        }
        String permissionCode = String.valueOf(tool.get("permission_code"));
        boolean authorized = permissions.has(user, permissionCode) || hasGrant(user, code);
        if (!authorized) {
            throw ApiException.forbidden("Tool permission denied. Submit an access request first.");
        }
        validate(tool, args);
        enforceRate(user, tool);
        String argHash = hash(objectMapper.writeValueAsString(new TreeMap<>(args)));
        String idemKey = runId + ":" + code + ":" + argHash;
        if (((Number) tool.getOrDefault("idempotent_flag", 1)).intValue() == 1 && idempotency.containsKey(idemKey)) {
            @SuppressWarnings("unchecked")
            ToolResult cached = (ToolResult) idempotency.get(idemKey);
            return new ToolResult(cached.success(), cached.output(), 0, 0, true, cached.errorCode());
        }
        long started = System.currentTimeMillis();
        int retries = 0;
        RuntimeException lastError = null;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            try {
                Object output = executeHttp(tool, args, user, runId);
                long cost = System.currentTimeMillis() - started;
                ToolResult result = new ToolResult(true, output, cost, retries, false, null);
                if (((Number) tool.getOrDefault("idempotent_flag", 1)).intValue() == 1) {
                    idempotency.put(idemKey, result);
                }
                recordSuccess(tool, cost);
                log(user, runId, appId, code, args, output, "SUCCESS", cost, retries, idemKey, null);
                return result;
            } catch (ApiException ex) {
                lastError = ex;
                if (ex.getCode() < 500) break;
            } catch (Exception ex) {
                lastError = new ApiException(502, "Tool invocation failed");
            }
            retries++;
            // 最后一次失败后不再休眠，直接进入失败审计和熔断流程。
            if (attempt + 1 >= maxAttempts) break;
            try {
                // 按配置执行有界指数退避，避免大尝试次数造成移位溢出。
                Thread.sleep(retryDelayMs(retries));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        long cost = System.currentTimeMillis() - started;
        recordFailure(tool);
        String errorCode = lastError instanceof ApiException api ? String.valueOf(api.getCode()) : "TOOL_ERROR";
        log(user, runId, appId, code, args, Map.of("error", "Tool temporarily unavailable"), "FAILED", cost, retries, idemKey, errorCode);
        throw new ApiException(503, "Tool temporarily unavailable. Please try again later.");
    }

    /** 计算重试等待时间，并在乘法前检查配置上限以避免 long 溢出。 */
    private long retryDelayMs(int retryNumber) {
        long delay = retryBaseMs;
        for (int attempt = 0; attempt < retryNumber && delay < retryMaxMs; attempt++) {
            delay = delay > retryMaxMs / 2 ? retryMaxMs : delay * 2;
        }
        return Math.min(delay, retryMaxMs);
    }

    /** 探测 MCP 服务并持久化健康状态。 */
    public Map<String, Object> health(long serverId, long tenantId) {
        Map<String, Object> server = jdbc.queryForMap(
                "SELECT * FROM agt_mcp_server WHERE server_id=? AND tenant_id=? AND del_flag=0", serverId, tenantId);
        String health = "HEALTHY";
        long started = System.currentTimeMillis();
        if (!demoMode) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(String.valueOf(server.get("endpoint_url"))))
                        .timeout(healthTimeout).header("Accept", "application/json").GET().build();
                HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
                health = response.statusCode() < 500 ? "HEALTHY" : "UNHEALTHY";
            } catch (Exception ex) {
                health = "UNHEALTHY";
            }
        }
        jdbc.update("UPDATE agt_mcp_server SET health_status=?,last_heartbeat=? WHERE server_id=? AND tenant_id=?",
                health, LocalDateTime.now(), serverId, tenantId);
        return Map.of("serverId", serverId, "health", health, "latencyMs", System.currentTimeMillis() - started,
                "mode", demoMode ? "DEMO" : "LIVE");
    }

    /** 列出注册到服务的工具，并刷新服务工具计数。 */
    public List<Map<String, Object>> discover(long serverId, long tenantId) {
        jdbc.queryForMap("SELECT * FROM agt_mcp_server WHERE server_id=? AND tenant_id=? AND del_flag=0", serverId, tenantId);
        List<Map<String, Object>> tools = jdbc.queryForList(
                "SELECT * FROM agt_tool WHERE server_id=? AND tenant_id=? AND del_flag=0 ORDER BY tool_code", serverId, tenantId);
        jdbc.update("UPDATE agt_mcp_server SET tool_count=? WHERE server_id=? AND tenant_id=?", tools.size(), serverId, tenantId);
        return tools;
    }

    /** 执行确定性演示工具，或向 MCP 服务发送 JSON-RPC 2.0 请求。 */
    private Object executeHttp(Map<String, Object> tool, Map<String, Object> args, AuthUser user, Long runId) {
        if (demoMode) {
            return switch (String.valueOf(tool.get("tool_code"))) {
                case "rail.fault.query" -> Map.of("benchId", args.getOrDefault("benchId", "BENCH-A03"), "code", "PTO_017",
                        "severity", "WARNING", "message", "升弓联锁信号异常", "recommendedAction", "检查联锁输入与升弓电磁阀");
                case "rail.manual.search" -> Map.of("results", List.of(Map.of("docId", 10101, "page", 18,
                        "title", "受电弓安全操作规程", "snippet", "检查控制电源、气路压力与升弓电磁阀状态。")));
                case "rail.bench.reset" -> Map.of("benchId", args.get("benchId"), "reset", true,
                        "message", "演示环境：台架复位指令已模拟执行");
                case "edu.course.get" -> Map.of("courseId", args.getOrDefault("courseId", "RAIL-101"),
                        "name", "牵引系统实训", "progress", 68, "nextLesson", "受电弓联锁故障排查");
                case "rag.document.parse" -> Map.of("docId", args.get("docId"), "status", "PARSED", "chunks", 12);
                default -> Map.of("success", true, "tool", tool.get("tool_code"), "echo", args);
            };
        }
        Map<String, Object> server = jdbc.queryForMap(
                "SELECT * FROM agt_mcp_server WHERE server_id=? AND tenant_id=? AND del_flag=0",
                tool.get("server_id"), user.tenantId());
        Map<String, Object> payload = Map.of("jsonrpc", "2.0", "id", SnowflakeId.next(), "method", tool.get("method_name"),
                "params", Map.of("name", tool.get("tool_code"), "arguments", args,
                        "context", Map.of("tenantId", user.tenantId(), "userId", user.userId(), "runId", runId == null ? 0 : runId)));
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(String.valueOf(server.get("endpoint_url"))))
                    .timeout(Duration.ofMillis(((Number) tool.getOrDefault("timeout_ms", 10000)).longValue()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload))).build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 500) throw new ApiException(502, "Tool upstream error");
            JsonNode root = objectMapper.readTree(response.body());
            if (root.has("error")) throw new ApiException(502, "Tool RPC error");
            return root.path("result");
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(502, "Tool connection failed");
        }
    }

    /** 校验必需字段、已知属性、基础类型和简单枚举成员。 */
    private void validate(Map<String, Object> tool, Map<String, Object> args) {
        try {
            JsonNode schema = objectMapper.readTree(String.valueOf(tool.get("schema_json")));
            for (JsonNode required : schema.path("required")) {
                if (!args.containsKey(required.asString())) {
                    throw ApiException.badRequest("Missing tool parameter: " + required.asString());
                }
            }
            var properties = schema.path("properties");
            for (var entry : args.entrySet()) {
                JsonNode property = properties.path(entry.getKey());
                if (property.isMissingNode()) throw ApiException.badRequest("Unknown tool parameter: " + entry.getKey());
                String type = property.path("type").asString("string");
                Object value = entry.getValue();
                boolean valid = switch (type) {
                    case "string" -> value instanceof String;
                    case "integer", "number" -> value instanceof Number;
                    case "boolean" -> value instanceof Boolean;
                    case "object" -> value instanceof Map<?, ?>;
                    case "array" -> value instanceof List<?>;
                    default -> true;
                };
                if (!valid) throw ApiException.badRequest("Invalid type for tool parameter: " + entry.getKey());
                if (property.has("enum") && !property.path("enum").toString().contains("\"" + value + "\"")) {
                    throw ApiException.badRequest("Tool parameter is outside the allowed values: " + entry.getKey());
                }
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("Invalid tool schema");
        }
    }

    /** 临时授权由 IAM 服务基于签名身份和租户范围裁决。 */
    private boolean hasGrant(AuthUser user, String toolCode) {
        Boolean granted = internal.post("iam-service", "/internal/auth/tool-grant/check",
                Map.of("toolCode", toolCode), Boolean.class);
        return Boolean.TRUE.equals(granted);
    }

    private void enforceRate(AuthUser user, Map<String, Object> tool) {
        long second = System.currentTimeMillis() / 1000;
        String key = user.tenantId() + ":" + tool.get("tool_code");
        RateWindow window = rates.compute(key, (k, old) -> old == null || old.second() != second
                ? new RateWindow(second, new AtomicInteger()) : old);
        if (window.count().incrementAndGet() > ((Number) tool.getOrDefault("rate_limit_qps", 10)).intValue()) {
            throw ApiException.tooMany("Tool rate limit exceeded");
        }
    }

    private void recordSuccess(Map<String, Object> tool, long cost) {
        jdbc.update("UPDATE agt_tool SET invoke_count=invoke_count+1,avg_cost_ms=ROUND((avg_cost_ms*invoke_count+?)/(invoke_count+1)),fail_count=0,circuit_state='CLOSED',health_status='HEALTHY' WHERE tool_id=?",
                cost, tool.get("tool_id"));
        circuits.remove(String.valueOf(tool.get("tool_code")));
    }

    private void recordFailure(Map<String, Object> tool) {
        jdbc.update("UPDATE agt_tool SET fail_count=fail_count+1 WHERE tool_id=?", tool.get("tool_id"));
        String key = String.valueOf(tool.get("tool_code"));
        Circuit circuit = circuits.compute(key, (k, old) -> new Circuit(old == null ? 1 : old.failures() + 1, System.currentTimeMillis()));
        if (circuit.failures() >= circuitFailureThreshold) {
            jdbc.update("UPDATE agt_tool SET circuit_state='OPEN',health_status='UNHEALTHY',status='OFFLINE' WHERE tool_id=?", tool.get("tool_id"));
        }
    }

    private void log(AuthUser user, Long runId, Long appId, String code, Map<String, Object> input, Object output,
                     String status, long cost, int retries, String idemKey, String errorCode) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO agt_tool_invoke_log(log_id,tenant_id,run_id,app_id,user_id,tool_code,input_json,output_json,status,cost_ms,retry_count,idempotency_key,error_code,trace_id,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                SnowflakeId.next(), user.tenantId(), runId, appId, user.userId(), code, objectMapper.writeValueAsString(input),
                objectMapper.writeValueAsString(output), status, cost, retries, idemKey, errorCode,
                com.railway.agent.common.TraceContext.current(), now, now, user.userId());
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
