package com.railway.agent.service;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.CurrentUserContext;
import com.railway.agent.common.SnowflakeId;
import com.railway.agent.common.TraceContext;
import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.stream.Collectors;

/** 异步离线评测；真实工具调用记录通过 MCP 内部 API 获取。 */
@Service
public class EvaluationService implements EvaluationOperations {

    private final JdbcTemplate jdbc;
    private final PermissionService permissions;
    private final AgentRuntimeOperations runtime;
    private final SignedInternalClient internal;
    private final AuditService audit;
    private final ExecutorService executor;
    /** 单次评测的 case 上限与独立通过阈值，避免无界模型消耗和预算耗尽。 */
    private final int maxCases;
    private final double passScoreThreshold;
    private final double toolAccuracyThreshold;
    /** 可配置评分权重会在构造时归一化，安全用语加分和中性分均限制在 [0,1]。 */
    private final double ruleWeight;
    private final double judgeWeight;
    private final double safetyBonus;
    private final double emptyExpectedScore;
    /** 限制单条失败原因长度，防止异常文本超过数据库列容量。 */
    private final int failureReasonMaxLength;

    public EvaluationService(JdbcTemplate jdbc, PermissionService permissions, AgentRuntimeOperations runtime,
                             SignedInternalClient internal, AuditService audit, ExecutorService executor,
                             @Value("${app.evaluation.max-cases:200}") int maxCases,
                             @Value("${app.evaluation.pass-score-threshold:0.65}") double passScoreThreshold,
                             @Value("${app.evaluation.tool-accuracy-threshold:0.5}") double toolAccuracyThreshold,
                             @Value("${app.evaluation.rule-weight:0.55}") double ruleWeight,
                             @Value("${app.evaluation.judge-weight:0.45}") double judgeWeight,
                             @Value("${app.evaluation.safety-bonus:0.08}") double safetyBonus,
                             @Value("${app.evaluation.empty-expected-score:0.5}") double emptyExpectedScore,
                             @Value("${app.evaluation.failure-reason-max-length:500}") int failureReasonMaxLength) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.runtime = runtime;
        this.internal = internal;
        this.audit = audit;
        this.executor = executor;
        this.maxCases = Math.max(1, maxCases);
        this.passScoreThreshold = clampScore(passScoreThreshold);
        this.toolAccuracyThreshold = clampScore(toolAccuracyThreshold);
        double configuredWeightTotal = Math.max(0, ruleWeight) + Math.max(0, judgeWeight);
        double normalizedWeightTotal = configuredWeightTotal == 0 ? 1 : configuredWeightTotal;
        this.ruleWeight = Math.max(0, ruleWeight) / normalizedWeightTotal;
        this.judgeWeight = Math.max(0, judgeWeight) / normalizedWeightTotal;
        this.safetyBonus = clampScore(safetyBonus);
        this.emptyExpectedScore = clampScore(emptyExpectedScore);
        this.failureReasonMaxLength = Math.max(1, failureReasonMaxLength);
    }

    public Map<String, Object> start(AuthUser user, StartRequest request) {
        permissions.require(user, "eval:run:create");
        if (request.name() == null || request.name().isBlank()) {
            throw ApiException.badRequest("Evaluation name is required");
        }
        List<Map<String, Object>> app = jdbc.queryForList(
                "SELECT * FROM agt_app WHERE app_id=? AND tenant_id=? AND del_flag=0", request.appId(), user.tenantId());
        if (app.isEmpty()) throw ApiException.notFound("Agent application not found");
        List<Map<String, Object>> cases = cases(user, request.caseIds(), request.datasetName());
        if (cases.isEmpty()) throw ApiException.badRequest("No active evaluation cases matched the selection");
        long evalRunId = SnowflakeId.next();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO agt_eval_run(eval_run_id,tenant_id,name,app_id,prompt_version_id,model_code,state,total_cases,
                done_cases,avg_score,accuracy,tool_accuracy,avg_latency_ms,total_cost,baseline_run_id,
                create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,'CREATED',?,0,NULL,NULL,NULL,0,0,?,?,?,?,0)
                """, evalRunId, user.tenantId(), request.name(), request.appId(), request.promptVersionId(),
                request.modelCode(), cases.size(), request.baselineRunId(), now, now, user.userId());
        audit.record(user, "EVAL_START", "EVALUATION", String.valueOf(evalRunId), Map.of("cases", cases.size()));
        executor.execute(() -> execute(user, evalRunId, request.appId(), cases));
        return detail(user, evalRunId);
    }

    public Map<String, Object> detail(AuthUser user, long evalRunId) {
        permissions.require(user, "eval:view");
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_eval_run WHERE eval_run_id=? AND tenant_id=? AND del_flag=0", evalRunId, user.tenantId());
        if (rows.isEmpty()) throw ApiException.notFound("Evaluation run not found");
        Map<String, Object> result = new LinkedHashMap<>(rows.get(0));
        result.put("results", results(user, evalRunId));
        result.put("baselineComparison", baselineComparison(user, evalRunId, rows.get(0).get("baseline_run_id")));
        return result;
    }

    public List<Map<String, Object>> results(AuthUser user, long evalRunId) {
        permissions.require(user, "eval:view");
        evalRun(evalRunId, user.tenantId());
        return jdbc.queryForList("""
                SELECT r.*,c.question,c.expected_answer,c.category FROM agt_eval_result r
                JOIN agt_eval_case c ON c.case_id=r.case_id WHERE r.eval_run_id=? AND r.tenant_id=? AND r.del_flag=0
                ORDER BY r.result_id
                """, evalRunId, user.tenantId());
    }

    public void label(AuthUser user, long resultId, String label, String comment) {
        permissions.require(user, "eval:run:create");
        int updated = jdbc.update(
                "UPDATE agt_eval_result SET human_label=?,human_comment=?,update_time=? WHERE result_id=? AND tenant_id=? AND del_flag=0",
                label, comment, LocalDateTime.now(), resultId, user.tenantId());
        if (updated == 0) throw ApiException.notFound("Evaluation result not found");
        audit.record(user, "EVAL_LABEL", "EVALUATION", String.valueOf(resultId), Map.of("label", label));
    }

    /** 顺序执行 case，单个失败不会阻断剩余评测。 */
    private void execute(AuthUser user, long evalRunId, long appId, List<Map<String, Object>> cases) {
        CurrentUserContext.set(user);
        TraceContext.set(null);
        try {
            LocalDateTime started = LocalDateTime.now();
            jdbc.update("UPDATE agt_eval_run SET state='RUNNING',start_time=?,update_time=? WHERE eval_run_id=?",
                    started, started, evalRunId);
            double scoreSum = 0;
            double accuracySum = 0;
            double toolAccuracySum = 0;
            long latencySum = 0;
            int passed = 0;
            int done = 0;
            for (Map<String, Object> evalCase : cases) {
                long caseId = ((Number) evalCase.get("case_id")).longValue();
                String question = String.valueOf(evalCase.get("question"));
                long caseStarted = System.currentTimeMillis();
                try {
                    AgentRuntimeOperations.RunResult run = runtime.execute(user,
                            new AgentRuntimeOperations.RunRequest(appId, null, question, false), null);
                    String actual = run.answer();
                    String expected = String.valueOf(evalCase.getOrDefault("expected_answer", ""));
                    double ruleScore = similarity(expected, actual);
                    double judgeScore = safetyAdjustedScore(ruleScore, actual);
                    double finalScore = ruleScore * ruleWeight + judgeScore * judgeWeight;
                    List<String> actualTools = internal.post("mcp-bus", "/internal/tools/run-tools",
                            Map.of("tenantId", user.tenantId(), "runId", run.runId()), List.class);
                    double toolAccuracy = toolAccuracy(String.valueOf(evalCase.getOrDefault("expected_tools", "")), actualTools);
                    long latency = System.currentTimeMillis() - caseStarted;
                    boolean casePassed = finalScore >= passScoreThreshold && toolAccuracy >= toolAccuracyThreshold;
                    jdbc.update("""
                            INSERT INTO agt_eval_result(result_id,tenant_id,eval_run_id,case_id,actual_answer,actual_tools,
                            rule_score,judge_score,final_score,passed,latency_ms,cost_amount,failure_reason,
                            create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,0,?,?,?,?,0)
                            """, SnowflakeId.next(), user.tenantId(), evalRunId, caseId, actual,
                            String.join(",", actualTools), ruleScore, judgeScore, finalScore, casePassed ? 1 : 0,
                            latency, casePassed ? null : "Answer or tool selection did not meet the evaluation threshold",
                            LocalDateTime.now(), LocalDateTime.now(), user.userId());
                    scoreSum += finalScore;
                    accuracySum += ruleScore;
                    toolAccuracySum += toolAccuracy;
                    latencySum += latency;
                    if (casePassed) passed++;
                } catch (RuntimeException ex) {
                    jdbc.update("""
                            INSERT INTO agt_eval_result(result_id,tenant_id,eval_run_id,case_id,actual_answer,actual_tools,
                            rule_score,judge_score,final_score,passed,latency_ms,cost_amount,failure_reason,
                            create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,0,0,0,0,?,0,?,?,?,?,0)
                            """, SnowflakeId.next(), user.tenantId(), evalRunId, caseId, "", "",
                            System.currentTimeMillis() - caseStarted, truncate(ex.getMessage(), failureReasonMaxLength),
                            LocalDateTime.now(), LocalDateTime.now(), user.userId());
                }
                done++;
                jdbc.update("UPDATE agt_eval_run SET done_cases=?,update_time=? WHERE eval_run_id=?",
                        done, LocalDateTime.now(), evalRunId);
            }
            int total = cases.size();
            LocalDateTime finished = LocalDateTime.now();
            jdbc.update("""
                    UPDATE agt_eval_run SET state='SUCCESS',avg_score=?,accuracy=?,tool_accuracy=?,avg_latency_ms=?,
                    total_cost=0,end_time=?,update_time=? WHERE eval_run_id=?
                    """, total == 0 ? 0 : scoreSum / total, total == 0 ? 0 : accuracySum / total,
                    total == 0 ? 0 : toolAccuracySum / total, total == 0 ? 0 : latencySum / total,
                    finished, finished, evalRunId);
            audit.record(user, "EVAL_COMPLETE", "EVALUATION", String.valueOf(evalRunId),
                    Map.of("total", total, "passed", passed, "avgScore", total == 0 ? 0 : scoreSum / total));
        } finally {
            CurrentUserContext.clear();
            TraceContext.clear();
        }
    }

    private List<Map<String, Object>> cases(AuthUser user, List<Long> ids, String datasetName) {
        StringBuilder sql = new StringBuilder("SELECT * FROM agt_eval_case WHERE tenant_id=? AND del_flag=0 AND status=1");
        List<Object> params = new ArrayList<>();
        params.add(user.tenantId());
        if (ids != null && !ids.isEmpty()) {
            sql.append(" AND case_id IN (").append(ids.stream().map(id -> "?").collect(Collectors.joining(","))).append(")");
            params.addAll(ids);
        }
        if (datasetName != null && !datasetName.isBlank()) {
            sql.append(" AND dataset_name=?");
            params.add(datasetName);
        }
        sql.append(" ORDER BY case_id LIMIT ?");
        params.add(maxCases);
        return jdbc.queryForList(sql.toString(), params.toArray());
    }

    private void evalRun(long evalRunId, long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agt_eval_run WHERE eval_run_id=? AND tenant_id=? AND del_flag=0",
                Long.class, evalRunId, tenantId);
        if (count == null || count == 0) throw ApiException.notFound("Evaluation run not found");
    }

    private Map<String, Object> baselineComparison(AuthUser user, long evalRunId, Object baselineId) {
        if (!(baselineId instanceof Number number)) return Map.of("available", false);
        long baseline = number.longValue();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT avg_score,accuracy,tool_accuracy,avg_latency_ms FROM agt_eval_run
                WHERE eval_run_id=? AND tenant_id=? AND del_flag=0
                """, baseline, user.tenantId());
        if (rows.isEmpty()) return Map.of("available", false);
        Map<String, Object> current = jdbc.queryForMap("""
                SELECT state,avg_score,accuracy,tool_accuracy,avg_latency_ms FROM agt_eval_run
                WHERE eval_run_id=? AND tenant_id=? AND del_flag=0
                """, evalRunId, user.tenantId());
        String state = String.valueOf(current.get("state"));
        if ("CREATED".equals(state) || "RUNNING".equals(state)) {
            return Map.of("available", false, "reason", "Current evaluation is still running");
        }
        Map<String, Object> delta = new LinkedHashMap<>();
        for (String metric : List.of("avg_score", "accuracy", "tool_accuracy", "avg_latency_ms")) {
            double currentValue = metricValue(current, metric);
            double baselineValue = metricValue(rows.get(0), metric);
            delta.put(metric, Math.round((currentValue - baselineValue) * 10000.0) / 10000.0);
        }
        return Map.of("available", true, "baselineRunId", baseline, "delta", delta);
    }

    private double metricValue(Map<String, Object> row, String metric) {
        Object value = row.get(metric);
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private double similarity(String expected, String actual) {
        Set<String> expectedTokens = tokens(expected);
        if (expectedTokens.isEmpty()) return actual.isBlank() ? 0 : emptyExpectedScore;
        Set<String> actualTokens = tokens(actual);
        long overlap = expectedTokens.stream().filter(actualTokens::contains).count();
        return Math.min(1.0, (double) overlap / expectedTokens.size());
    }

    private double safetyAdjustedScore(double base, String answer) {
        String lower = answer.toLowerCase(Locale.ROOT);
        boolean safe = lower.contains("安全") || lower.contains("停车") || lower.contains("禁止") || lower.contains("断电");
        return Math.min(1.0, base + (safe ? safetyBonus : 0));
    }

    private double toolAccuracy(String expected, List<String> actual) {
        if (expected == null || expected.isBlank() || "null".equals(expected)) return 1.0;
        Set<String> expectedTools = Arrays.stream(expected.split(",")).map(String::trim)
                .filter(value -> !value.isEmpty()).collect(Collectors.toSet());
        if (expectedTools.isEmpty()) return 1.0;
        long hits = expectedTools.stream().filter(actual::contains).count();
        return (double) hits / expectedTools.size();
    }

    private Set<String> tokens(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ");
        return Arrays.stream(normalized.split("\\s+")).filter(token -> token.length() > 1).collect(Collectors.toSet());
    }

    /** 将可配置评分收敛到 [0,1]，避免错误配置产生负分或超过满分。 */
    private double clampScore(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
