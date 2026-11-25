package com.railway.agent.service;

import com.railway.agent.security.AuthUser;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Agent 运行时的跨部署稳定契约。
 *
 * <p>单体与 agent-core 分别实现持久化和外部能力编排，但 HTTP 控制器、命令服务和评测服务
 * 只依赖本接口，避免共享模块绑定某一部署版本的具体实现。</p>
 */
public interface AgentRuntimeOperations {
    /** 同步和 SSE 执行端点共用的输入结构。 */
    record RunRequest(long appId, Long sessionId, String question, Boolean simulateFailure) {}

    /** 一个具名 SSE 事件；数据由控制器序列化。 */
    record RuntimeEvent(String type, Map<String, Object> data) {}

    /** 持久化完成后返回给 API 客户端的不可变执行摘要。 */
    record RunResult(long runId, Long sessionId, String state, String answer,
                     List<Map<String, Object>> steps, List<Map<String, Object>> citations,
                     int promptTokens, int completionTokens, String modelCode,
                     long latencyMs, String traceId) {}

    /** 执行一次完整 Agent 运行，并可选择发布阶段事件。 */
    RunResult execute(AuthUser user, RunRequest request, Consumer<RuntimeEvent> eventConsumer);

    /** 查询租户拥有的运行详情。 */
    Map<String, Object> runDetail(AuthUser user, long runId);

    /** 按时间顺序返回会话消息。 */
    List<Map<String, Object>> sessionMessages(AuthUser user, long sessionId);

    /** 列出当前用户会话。 */
    List<Map<String, Object>> sessions(AuthUser user, Long appId);

    /** 创建会话并返回主键。 */
    long createSession(AuthUser user, long appId, String title);

    /** 软删除当前用户会话。 */
    void deleteSession(AuthUser user, long sessionId);
}
