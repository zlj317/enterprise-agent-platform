package com.railway.agent.service;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.SnowflakeId;
import com.railway.agent.common.TraceContext;
import com.railway.agent.micro.OutboxService;
import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Agent 编排运行时；检索、模型、工具、配额和风控均通过签名内部边界调用。 */
@Service
public class AgentRuntimeService implements AgentRuntimeOperations {
    public record Generation(String text, String modelCode, int promptTokens, int completionTokens,
                             long costMs, boolean fallbackUsed) {}
    public record ToolResult(boolean success, Object output, long costMs, int retries,
                             boolean idempotentHit, String errorCode) {}
    public record RiskDecision(String action, String replacement, Long ruleId, String ruleName) {
        public boolean blocked() { return "BLOCK".equals(action); }
    }

    private final JdbcTemplate jdbc;
    private final PermissionService permissions;
    private final MemoryService memory;
    private final SignedInternalClient internal;
    private final AuditService audit;
    private final OutboxService outbox;
    private final ObjectMapper objectMapper;
    private final int maxIterations;
    private final int tokenBudget;
    private final long timeoutMs;

    public AgentRuntimeService(JdbcTemplate jdbc, PermissionService permissions, MemoryService memory,
                               SignedInternalClient internal, AuditService audit, OutboxService outbox,
                               ObjectMapper objectMapper, @Value("${app.runtime.max-iterations:6}") int maxIterations,
                               @Value("${app.runtime.token-budget:8000}") int tokenBudget,
                               @Value("${app.runtime.timeout-ms:60000}") long timeoutMs) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.memory = memory;
        this.internal = internal;
        this.audit = audit;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
        this.maxIterations = maxIterations;
        this.tokenBudget = tokenBudget;
        this.timeoutMs = timeoutMs;
    }

    /** 执行有界模型/工具循环，并持久化会话、检查点和最终结果。 */
    public RunResult execute(AuthUser user, RunRequest request, Consumer<RuntimeEvent> eventConsumer) {
        permissions.require(user, "chat:use");
        if (request.question() == null || request.question().isBlank()) {
            throw ApiException.badRequest("Question is required");
        }
        if (request.question().length() > 8000) {
            throw ApiException.badRequest("Question must be 8000 characters or fewer");
        }
        long started = System.currentTimeMillis();
        long deadline = started + timeoutMs;
        Map<String, Object> app = app(request.appId(), user.tenantId());
        long appId = ((Number) app.get("app_id")).longValue();
        long sessionId = session(user, appId, request.sessionId());
        internal.post("resource-quota", "/internal/quota/check", Map.of(
                "tenantId", user.tenantId(), "estimatedTokens",
                Math.min(tokenBudget, Math.max(256, request.question().length() / 2))), Void.class);

        long runId = SnowflakeId.next();
        String traceId = TraceContext.current();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO agt_run(run_id,tenant_id,app_id,session_id,user_id,run_type,input_text,state,iterations,
                prompt_tokens,completion_tokens,cost_ms,trace_id,start_time,create_time,update_time,create_by,del_flag)
                VALUES(?,?,?,?,?,'SYNC',?,'INIT',0,0,0,0,?,?,?,?,?,0)
                """, runId, user.tenantId(), appId, sessionId, user.userId(), request.question(), traceId,
                now, now, now, user.userId());
        int seq = nextMessageSeq(sessionId);
        jdbc.update("""
                INSERT INTO agt_message(msg_id,tenant_id,session_id,run_id,role,content,content_type,token_count,seq,
                citations,feedback,create_time,update_time,create_by,del_flag)
                VALUES(?,?,?,?, 'USER',?,'TEXT',?,?,NULL,0,?,?,?,0)
                """, SnowflakeId.next(), user.tenantId(), sessionId, runId, request.question(),
                Math.max(1, request.question().length() / 2), seq++, now, now, user.userId());
        jdbc.update("UPDATE agt_session SET msg_count=msg_count+1,last_active_time=?,update_time=? WHERE session_id=?",
                now, now, sessionId);
        emit(eventConsumer, "run_started", Map.of("runId", runId, "sessionId", sessionId, "traceId", traceId));

        int promptTokens = 0;
        int completionTokens = 0;
        int iterations = 0;
        int stepSeq = 1;
        try {
            jdbc.update("UPDATE agt_run SET state='RUNNING',update_time=? WHERE run_id=?", LocalDateTime.now(), runId);
            RiskDecision inputDecision = inspect(user, "INPUT", request.question(), runId);
            step(runId, stepSeq++, "INPUT", request.question(), inputDecision.action(), "OK", 0, user);
            if (inputDecision.blocked()) {
                return blocked(user, appId, sessionId, runId, inputDecision,
                        "输入内容未通过企业安全策略，请调整后重试。", started, eventConsumer);
            }
            String question = inputDecision.replacement() == null ? request.question() : inputDecision.replacement();
            emit(eventConsumer, "input_accepted", Map.of("action", inputDecision.action()));

            Map<String, Object> retrieval = internal.postMap("rag-service", "/internal/knowledge/retrieve",
                    Map.of("tenantId", user.tenantId(), "app", app, "question", question, "topK", 5));
            String kbContext = String.valueOf(retrieval.getOrDefault("context", ""));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> citations = (List<Map<String, Object>>) retrieval.getOrDefault("citations", List.of());
            step(runId, stepSeq++, "RETRIEVAL", question, kbContext, "OK", 0, user);
            emit(eventConsumer, "retrieval_completed", Map.of("citationCount", citations.size(), "citations", citations));

            StringBuilder context = new StringBuilder();
            String memoryPolicy = String.valueOf(app.getOrDefault("memory_policy", "SHORT"));
            if (!"NONE".equals(memoryPolicy)) {
                int memoryWindow = Math.max(1, Math.min(((Number) app.getOrDefault("memory_window", 10)).intValue(), 30));
                List<Map<String, Object>> recent = jdbc.queryForList("""
                        SELECT role,content FROM agt_message WHERE session_id=? AND tenant_id=? AND seq<? AND del_flag=0
                        ORDER BY seq DESC LIMIT ?
                        """, sessionId, user.tenantId(), seq - 1, memoryWindow * 2);
                Collections.reverse(recent);
                if (!recent.isEmpty()) {
                    context.append("最近对话：\n");
                    for (Map<String, Object> message : recent) {
                        context.append("USER".equals(message.get("role")) ? "学员：" : "助教：")
                                .append(message.get("content")).append('\n');
                    }
                    context.append('\n');
                }
            }
            if ("LONG".equals(memoryPolicy)) {
                String remembered = memory.contextFor(user, appId, question);
                if (!remembered.isBlank()) context.append("用户记忆：\n").append(remembered).append("\n\n");
            }
            if (!kbContext.isBlank()) context.append("知识库依据：\n").append(kbContext);

            List<Map<String, Object>> candidates = appTools(appId, user.tenantId());
            Set<String> invoked = new HashSet<>();
            for (int iteration = 0; iteration < Math.min(maxIterations, 4); iteration++) {
                checkDeadline(deadline);
                iterations = iteration + 1;
                jdbc.update("UPDATE agt_run SET iterations=?,update_time=? WHERE run_id=?", iterations, LocalDateTime.now(), runId);
                Map<String, Object> selected = selectTool(candidates, question, invoked);
                if (selected == null) break;
                String code = String.valueOf(selected.get("tool_code"));
                Map<String, Object> args = toolArgs(code, question);
                long toolStarted = System.currentTimeMillis();
                emit(eventConsumer, "tool_started", Map.of("tool", code, "arguments", args));
                try {
                    ToolResult result = internal.post("mcp-bus", "/internal/tools/invoke", Map.of(
                            "code", code, "arguments", args, "runId", runId, "appId", appId), ToolResult.class);
                    context.append("\n\n工具 ").append(code).append(" 返回：\n").append(json(result.output()));
                    step(runId, stepSeq++, "TOOL_CALL", json(args), json(result.output()), "OK",
                            System.currentTimeMillis() - toolStarted, user);
                    emit(eventConsumer, "tool_completed", Map.of("tool", code, "output", result.output(),
                            "costMs", result.costMs(), "idempotentHit", result.idempotentHit()));
                } catch (ApiException ex) {
                    context.append("\n\n工具 ").append(code).append(" 暂不可用，请基于已有知识回答并提示联系管理员。");
                    step(runId, stepSeq++, "TOOL_CALL", json(args), ex.getMessage(), "ERROR",
                            System.currentTimeMillis() - toolStarted, user);
                    emit(eventConsumer, "tool_failed", Map.of("tool", code, "message", ex.getMessage()));
                }
                invoked.add(code);
            }

            checkDeadline(deadline);
            emit(eventConsumer, "model_started", Map.of("appId", appId));
            Generation generation = internal.post("model-gateway", "/internal/models/generate", Map.of(
                    "app", app, "question", question, "context", context.toString(),
                    "simulateFailure", Boolean.TRUE.equals(request.simulateFailure())), Generation.class);
            promptTokens = generation.promptTokens();
            completionTokens = generation.completionTokens();
            if (promptTokens + completionTokens > tokenBudget) {
                throw ApiException.tooMany("Run exceeded the configured token budget");
            }
            step(runId, stepSeq++, "MODEL", context.toString(), generation.text(), "OK", generation.costMs(), user);
            emit(eventConsumer, "model_completed", Map.of("model", generation.modelCode(),
                    "fallbackUsed", generation.fallbackUsed(), "promptTokens", promptTokens,
                    "completionTokens", completionTokens));

            RiskDecision outputDecision = inspect(user, "OUTPUT", generation.text(), runId);
            step(runId, stepSeq++, "OUTPUT_RISK", generation.text(), outputDecision.action(), "OK", 0, user);
            String answer;
            String state;
            if (outputDecision.blocked()) {
                answer = "该回答未通过企业安全策略，已阻止展示。请联系知识库管理员复核规则。";
                state = "BLOCKED";
            } else {
                answer = outputDecision.replacement() == null ? generation.text() : outputDecision.replacement();
                state = "SUCCESS";
            }
            LocalDateTime finished = LocalDateTime.now();
            long costMs = System.currentTimeMillis() - started;
            jdbc.update("""
                    UPDATE agt_run SET state=?,output_text=?,iterations=?,prompt_tokens=?,completion_tokens=?,cost_ms=?,
                    model_code=?,end_time=?,update_time=? WHERE run_id=?
                    """, state, answer, iterations, promptTokens, completionTokens, costMs,
                    generation.modelCode(), finished, finished, runId);
            jdbc.update("""
                    INSERT INTO agt_message(msg_id,tenant_id,session_id,run_id,role,content,content_type,token_count,seq,
                    citations,feedback,create_time,update_time,create_by,del_flag)
                    VALUES(?,?,?,?, 'ASSISTANT',?,'MARKDOWN',?,?,?,0,?,?,?,0)
                    """, SnowflakeId.next(), user.tenantId(), sessionId, runId, answer, completionTokens,
                    seq, json(citations), finished, finished, user.userId());
            jdbc.update("UPDATE agt_session SET msg_count=msg_count+1,last_active_time=?,update_time=? WHERE session_id=?",
                    finished, finished, sessionId);
            Double cost = internal.post("model-gateway", "/internal/models/cost", Map.of(
                    "tenantId", user.tenantId(), "modelCode", generation.modelCode(),
                    "promptTokens", promptTokens, "completionTokens", completionTokens), Double.class);
            outbox.append("AGENT_RUN_COMPLETED", user.tenantId(), user.userId(), runId, Map.of(
                    "tenantId", user.tenantId(), "userId", user.userId(), "appId", appId, "runId", runId,
                    "modelCode", generation.modelCode(), "promptTokens", promptTokens,
                    "completionTokens", completionTokens, "cost", cost == null ? 0 : cost));
            memory.remember(user, appId, question, runId);
            audit.record(user, "AGENT_RUN", "APP", String.valueOf(appId),
                    Map.of("runId", runId, "state", state, "model", generation.modelCode(), "citations", citations.size()));
            emit(eventConsumer, "answer", Map.of("runId", runId, "answer", answer, "citations", citations));
            emit(eventConsumer, "done", Map.of("runId", runId, "state", state, "latencyMs", costMs));
            return new RunResult(runId, sessionId, state, answer, steps(runId), citations, promptTokens,
                    completionTokens, generation.modelCode(), costMs, traceId);
        } catch (RuntimeException ex) {
            LocalDateTime finished = LocalDateTime.now();
            jdbc.update("UPDATE agt_run SET state='FAILED',error_code=?,error_msg=?,prompt_tokens=?,completion_tokens=?,cost_ms=?,end_time=?,update_time=? WHERE run_id=?",
                    ex instanceof ApiException api ? String.valueOf(api.getCode()) : "RUNTIME_ERROR",
                    truncate(ex.getMessage(), 500), promptTokens, completionTokens,
                    System.currentTimeMillis() - started, finished, finished, runId);
            audit.record(user, "AGENT_RUN_FAILED", "APP", String.valueOf(appId),
                    Map.of("runId", runId, "error", truncate(ex.getMessage(), 300)));
            emit(eventConsumer, "error", Map.of("runId", runId, "message", ex.getMessage()));
            throw ex;
        }
    }

    public Map<String, Object> runDetail(AuthUser user, long runId) {
        permissions.require(user, "monitor:run:view");
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_run WHERE run_id=? AND tenant_id=? AND del_flag=0", runId, user.tenantId());
        if (rows.isEmpty()) throw ApiException.notFound("Run not found");
        Map<String, Object> result = new LinkedHashMap<>(rows.get(0));
        result.put("steps", steps(runId));
        return result;
    }

    public List<Map<String, Object>> sessionMessages(AuthUser user, long sessionId) {
        permissions.require(user, "chat:use");
        session(sessionId, user);
        return jdbc.queryForList("SELECT * FROM agt_message WHERE session_id=? AND tenant_id=? AND del_flag=0 ORDER BY seq",
                sessionId, user.tenantId());
    }

    public List<Map<String, Object>> sessions(AuthUser user, Long appId) {
        permissions.require(user, "chat:use");
        return jdbc.queryForList("""
                SELECT s.*,a.app_name,a.icon FROM agt_session s JOIN agt_app a ON a.app_id=s.app_id
                WHERE s.tenant_id=? AND s.user_id=? AND s.del_flag=0 AND (? IS NULL OR s.app_id=?)
                ORDER BY s.last_active_time DESC LIMIT 100
                """, user.tenantId(), user.userId(), appId, appId);
    }

    public long createSession(AuthUser user, long appId, String title) {
        permissions.require(user, "chat:use");
        app(appId, user.tenantId());
        return session(user, appId, null, title == null || title.isBlank() ? "新对话" : title);
    }

    public void deleteSession(AuthUser user, long sessionId) {
        permissions.require(user, "chat:use");
        session(sessionId, user);
        jdbc.update("UPDATE agt_session SET del_flag=1,update_time=? WHERE session_id=? AND tenant_id=? AND user_id=?",
                LocalDateTime.now(), sessionId, user.tenantId(), user.userId());
        jdbc.update("UPDATE agt_message SET del_flag=1,update_time=? WHERE session_id=? AND tenant_id=?",
                LocalDateTime.now(), sessionId, user.tenantId());
    }

    private Map<String, Object> app(long appId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_app WHERE app_id=? AND tenant_id=? AND del_flag=0", appId, tenantId);
        if (rows.isEmpty()) throw ApiException.notFound("Agent application not found");
        if (((Number) rows.get(0).getOrDefault("status", 0)).intValue() != 1) {
            throw ApiException.forbidden("Agent application is not published");
        }
        return rows.get(0);
    }

    private long session(AuthUser user, long appId, Long requestedId) {
        return session(user, appId, requestedId, null);
    }

    private long session(AuthUser user, long appId, Long requestedId, String title) {
        if (requestedId != null) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT app_id FROM agt_session WHERE session_id=? AND tenant_id=? AND user_id=? AND del_flag=0",
                    requestedId, user.tenantId(), user.userId());
            if (rows.isEmpty()) throw ApiException.notFound("Session not found");
            if (((Number) rows.get(0).get("app_id")).longValue() != appId) {
                throw ApiException.badRequest("Session does not belong to the selected Agent application");
            }
            return requestedId;
        }
        long id = SnowflakeId.next();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO agt_session(session_id,tenant_id,app_id,user_id,title,msg_count,status,channel,device_context,
                last_active_time,expire_time,create_time,update_time,create_by,del_flag)
                VALUES(?,?,?,?,?,0,1,'WEB',NULL,?,?,?,?,?,0)
                """, id, user.tenantId(), appId, user.userId(), title == null ? "新对话" : truncate(title, 40),
                now, now.plusDays(30), now, now, user.userId());
        return id;
    }

    private void session(long sessionId, AuthUser user) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_session WHERE session_id=? AND tenant_id=? AND user_id=? AND del_flag=0",
                Long.class, sessionId, user.tenantId(), user.userId());
        if (count == null || count == 0) throw ApiException.notFound("Session not found");
    }

    /** 应用绑定由 Agent 拥有，工具详情由 MCP 总线按 ID 解析。 */
    private List<Map<String, Object>> appTools(long appId, long tenantId) {
        List<Long> ids = jdbc.queryForList("""
                SELECT tool_id FROM agt_app_tool WHERE app_id=? AND tenant_id=? AND enabled=1 AND del_flag=0 ORDER BY sort_no
                """, Long.class, appId, tenantId);
        if (ids.isEmpty()) return List.of();
        return internal.post("mcp-bus", "/internal/tools/resolve",
                Map.of("tenantId", tenantId, "toolIds", ids), List.class);
    }

    private Map<String, Object> selectTool(List<Map<String, Object>> candidates, String question, Set<String> invoked) {
        String q = question.toLowerCase(Locale.ROOT);
        for (Map<String, Object> tool : candidates) {
            String code = String.valueOf(tool.get("tool_code"));
            if (invoked.contains(code)) continue;
            boolean matches = switch (code) {
                case "rail.fault.query" -> q.contains("故障码") || q.contains("pto") || q.contains("台架");
                case "rail.manual.search" -> q.contains("手册") || q.contains("规程") || q.contains("资料");
                case "rail.bench.reset" -> q.contains("复位") || q.contains("重置");
                case "edu.course.get" -> q.contains("课程") || q.contains("学习进度");
                default -> false;
            };
            if (matches) return tool;
        }
        return null;
    }

    private Map<String, Object> toolArgs(String code, String question) {
        Matcher bench = Pattern.compile("(?:台架(?:编号)?|bench)\\s*[:：]?\\s*([A-Za-z0-9-]+)",
                Pattern.CASE_INSENSITIVE).matcher(question);
        String benchId = bench.find() ? bench.group(1).toUpperCase(Locale.ROOT) : "BENCH-A03";
        return switch (code) {
            case "rail.fault.query", "rail.bench.reset" -> Map.of("benchId", benchId);
            case "rail.manual.search" -> Map.of("query", question);
            case "edu.course.get" -> Map.of("courseId", "RAIL-101");
            default -> Map.of();
        };
    }

    private RiskDecision inspect(AuthUser user, String direction, String content, long runId) {
        return internal.post("audit-security", "/internal/risk/inspect", Map.of(
                "tenantId", user.tenantId(), "direction", direction, "content", content, "runId", runId),
                RiskDecision.class);
    }

    private RunResult blocked(AuthUser user, long appId, Long sessionId, long runId, RiskDecision decision,
                              String answer, long started, Consumer<RuntimeEvent> eventConsumer) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("UPDATE agt_run SET state='BLOCKED',output_text=?,error_code='RISK_BLOCK',error_msg=?,end_time=?,update_time=? WHERE run_id=?",
                answer, decision.ruleName(), now, now, runId);
        int seq = nextMessageSeq(sessionId);
        jdbc.update("""
                INSERT INTO agt_message(msg_id,tenant_id,session_id,run_id,role,content,content_type,token_count,seq,
                citations,feedback,create_time,update_time,create_by,del_flag)
                VALUES(?,?,?,?, 'ASSISTANT',?,'MARKDOWN',1,?,NULL,0,?,?,?,0)
                """, SnowflakeId.next(), user.tenantId(), sessionId, runId, answer, seq, now, now, user.userId());
        jdbc.update("UPDATE agt_session SET msg_count=msg_count+1,last_active_time=?,update_time=? WHERE session_id=?",
                now, now, sessionId);
        audit.record(user, "AGENT_RUN_BLOCKED", "APP", String.valueOf(appId),
                Map.of("runId", runId, "rule", decision.ruleName()));
        emit(eventConsumer, "answer", Map.of("runId", runId, "answer", answer, "citations", List.of()));
        emit(eventConsumer, "done", Map.of("runId", runId, "state", "BLOCKED", "latencyMs", System.currentTimeMillis() - started));
        return new RunResult(runId, sessionId, "BLOCKED", answer, steps(runId), List.of(), 0, 0,
                "risk-engine", System.currentTimeMillis() - started, TraceContext.current());
    }

    private int nextMessageSeq(long sessionId) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(seq),0) FROM agt_message WHERE session_id=? AND del_flag=0",
                Integer.class, sessionId);
        return max == null ? 1 : max + 1;
    }

    private List<Map<String, Object>> steps(long runId) {
        return jdbc.queryForList("SELECT * FROM agt_step WHERE run_id=? AND del_flag=0 ORDER BY seq", runId);
    }

    private void step(long runId, int seq, String type, String input, String output, String status, long costMs, AuthUser user) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO agt_step(step_id,tenant_id,run_id,seq,step_type,input_snapshot,output_snapshot,status,cost_ms,
                create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,0)
                """, SnowflakeId.next(), user.tenantId(), runId, seq, type, truncate(input, 12000),
                truncate(output, 12000), status, costMs, now, now, user.userId());
    }

    private void emit(Consumer<RuntimeEvent> consumer, String type, Map<String, Object> data) {
        if (consumer != null) consumer.accept(new RuntimeEvent(type, data));
    }

    private void checkDeadline(long deadline) {
        if (System.currentTimeMillis() > deadline) throw new ApiException(408, "Agent run timed out");
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize runtime data", ex);
        }
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
