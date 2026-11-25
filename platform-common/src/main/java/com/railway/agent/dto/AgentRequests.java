package com.railway.agent.dto;

/**
 * Agent 会话命令接口共用的请求 DTO。
 *
 * <p>单体与微服务使用同一组传输契约，Controller 不再承载嵌套请求类型。</p>
 */
public final class AgentRequests {
    /** 工具类不允许实例化。 */
    private AgentRequests() {
    }

    /** 在已有应用下创建会话的客户端入参。 */
    public record SessionRequest(long appId, String title) {
    }

    /** 消息反馈值；运行界面使用正/负整数选项。 */
    public record FeedbackRequest(int feedback) {
    }

    /** 与应用版本快照一起保存的可选发布说明。 */
    public record PublishRequest(String changeNote) {
    }
}
