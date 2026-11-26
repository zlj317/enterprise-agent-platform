package com.railway.agent.api;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.CurrentUserContext;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.TraceContext;
import com.railway.agent.dto.AgentRequests.FeedbackRequest;
import com.railway.agent.dto.AgentRequests.PublishRequest;
import com.railway.agent.dto.AgentRequests.SessionRequest;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import com.railway.agent.service.AgentCommandService;
import com.railway.agent.service.AgentRuntimeOperations;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Agent 执行、SSE 对话、会话、反馈和应用版本管理的 HTTP 边界。
 *
 * <p>本类只处理路由、参数绑定、SSE 线程上下文和统一响应；命令业务委托给
 * {@link AgentCommandService}，运行时委托给 {@link AgentRuntimeOperations}。</p>
 */
@ConditionalOnProperty(prefix = "app.features", name = "agent", havingValue = "true")
@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {
    /** 有界模型/工具循环和会话读取。 */
    private final AgentRuntimeOperations runtime;
    /** 会话命令、发布和回滚编排。 */
    private final AgentCommandService commands;
    /** SSE 前的显式动作授权。 */
    private final PermissionService permissions;
    /** 同步运行幂等执行。 */
    private final IdempotencyService idempotency;
    /** SSE 事件 JSON 序列化。 */
    private final ObjectMapper objectMapper;
    /** 将长耗时流式执行移出 Servlet 请求线程。 */
    private final ExecutorService executor;
    /** 单条 SSE 连接超时，由配置文件注入。 */
    private final long streamTimeoutMs;

    /** 注入 HTTP 适配依赖和可配置超时。 */
    public AgentController(AgentRuntimeOperations runtime, AgentCommandService commands, PermissionService permissions,
                           IdempotencyService idempotency, ObjectMapper objectMapper, ExecutorService executor,
                           @Value("${app.agent.stream-timeout-ms:65000}") long streamTimeoutMs) {
        if (streamTimeoutMs < 1) {
            throw new IllegalArgumentException("app.agent.stream-timeout-ms must be positive");
        }
        this.runtime = runtime;
        this.commands = commands;
        this.permissions = permissions;
        this.idempotency = idempotency;
        this.objectMapper = objectMapper;
        this.executor = executor;
        this.streamTimeoutMs = streamTimeoutMs;
    }

    /** 执行一次完整 Agent 运行。 */
    @PostMapping("/runs")
    public ApiResponse<AgentRuntimeOperations.RunResult> run(@AuthenticationPrincipal AuthUser user,
            @RequestBody AgentRuntimeOperations.RunRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank()) {
            throw com.railway.agent.common.ApiException.badRequest("Idempotency-Key header is required");
        }
        return ApiResponse.ok(idempotency.execute(user.userId() + ":agent:run:" + request.appId() + ":" + key,
                () -> runtime.execute(user, request, null)));
    }

    /** 流式发送阶段事件，持久化仍在运行时中完整执行。 */
    @PostMapping(value = "/runs/stream", produces = "text/event-stream")
    public SseEmitter stream(@AuthenticationPrincipal AuthUser user, @RequestBody AgentRuntimeOperations.RunRequest request,
            HttpServletResponse response) {
        permissions.require(user, "chat:use");
        // SSE 结束后直接关闭连接，以明确 EOF 边界兼容会省略 chunked 终止块的 Servlet 容器实现。
        response.setHeader("Connection", "close");
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(streamTimeoutMs);
        executor.execute(() -> {
            // Servlet 线程上下文不会自动传播到线程池。
            CurrentUserContext.set(user);
            TraceContext.set(null);
            try {
                runtime.execute(user, request, event -> {
                    try {
                        emitter.send(SseEmitter.event().name(event.type())
                                .data(objectMapper.writeValueAsString(event.data())));
                    } catch (IOException ignored) {
                        // 浏览器断开不能取消持久化、配额结算或审计。
                    }
                });
                emitter.complete();
            } catch (RuntimeException ex) {
                try {
                    emitter.send(SseEmitter.event().name("error").data(Map.of("message", ex.getMessage())));
                } catch (IOException ignored) {
                    // 客户端已断开。
                }
                emitter.complete();
            } finally {
                // 防止线程池复用期间串租户或串追踪信息。
                CurrentUserContext.clear();
                TraceContext.clear();
            }
        });
        return emitter;
    }

    /** 查询运行详情。 */
    @GetMapping("/runs/{runId}")
    public ApiResponse<Map<String, Object>> run(@AuthenticationPrincipal AuthUser user, @PathVariable long runId) {
        return ApiResponse.ok(runtime.runDetail(user, runId));
    }

    /** 列出当前用户会话。 */
    @GetMapping("/sessions")
    public ApiResponse<List<Map<String, Object>>> sessions(@AuthenticationPrincipal AuthUser user,
            @RequestParam(required = false) Long appId) {
        return ApiResponse.ok(runtime.sessions(user, appId));
    }

    /** 创建会话并返回完整数据库记录。 */
    @PostMapping("/sessions")
    public ApiResponse<Map<String, Object>> createSession(@AuthenticationPrincipal AuthUser user,
            @RequestBody SessionRequest request, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(commands.createSession(user, request, key));
    }

    /** 软删除当前用户会话。 */
    @DeleteMapping("/sessions/{sessionId}")
    public ApiResponse<Void> deleteSession(@AuthenticationPrincipal AuthUser user, @PathVariable long sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        commands.deleteSession(user, sessionId, key);
        return ApiResponse.ok("Session deleted", null);
    }

    /** 按时间顺序返回会话消息。 */
    @GetMapping("/sessions/{sessionId}/messages")
    public ApiResponse<List<Map<String, Object>>> messages(@AuthenticationPrincipal AuthUser user,
            @PathVariable long sessionId) {
        return ApiResponse.ok(runtime.sessionMessages(user, sessionId));
    }

    /** 保存当前用户消息反馈。 */
    @PutMapping("/messages/{messageId}/feedback")
    public ApiResponse<Void> feedback(@AuthenticationPrincipal AuthUser user, @PathVariable long messageId,
            @RequestBody FeedbackRequest request, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        commands.feedback(user, messageId, request, key);
        return ApiResponse.ok("Feedback saved", null);
    }

    /** 发布应用快照。 */
    @PostMapping("/apps/{appId}/publish")
    public ApiResponse<Map<String, Object>> publish(@AuthenticationPrincipal AuthUser user, @PathVariable long appId,
            @RequestBody PublishRequest request, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(commands.publish(user, appId, request, key));
    }

    /** 回滚应用快照。 */
    @PostMapping("/apps/{appId}/rollback/{versionId}")
    public ApiResponse<Map<String, Object>> rollback(@AuthenticationPrincipal AuthUser user, @PathVariable long appId,
            @PathVariable long versionId, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(commands.rollback(user, appId, versionId, key));
    }
}
