package com.railway.agent.api;

import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 单体版的完整资源注册表。
 *
 * <p>公开路由键、数据表、主键和权限都在这里固定声明；通用 Service 只接受该注册表产生的
 * {@link ResourceSpec}，因此浏览器无法指定任意 SQL 标识符。</p>
 */
@Component
public class MonolithResourceRegistry implements ResourceRegistry {
    /** 单体部署单元名称，用于区分共享注册表的日志来源。 */
    @Override
    public String serviceName() {
        return "monolith";
    }

    /** 平台通用资源路由映射。 */
    private static final Map<String, ResourceSpec> SPECS = Map.ofEntries(
            Map.entry("tenants", new ResourceSpec("sys_tenant", "tenant_id", "sys:tenant:manage", "sys:tenant:manage")),
            Map.entry("orgs", new ResourceSpec("sys_org", "org_id", "sys:org:manage", "sys:org:manage")),
            Map.entry("depts", new ResourceSpec("sys_dept", "dept_id", "sys:org:manage", "sys:org:manage")),
            Map.entry("users", new ResourceSpec("sys_user", "user_id", "sys:user:manage", "sys:user:manage")),
            Map.entry("groups", new ResourceSpec("sys_user_group", "group_id", "sys:group:manage", "sys:group:manage")),
            Map.entry("roles", new ResourceSpec("sys_role", "role_id", "sys:role:grant", "sys:role:grant")),
            Map.entry("data-scopes", new ResourceSpec("sys_data_scope", "scope_id", "sys:role:grant", "sys:role:grant")),
            Map.entry("quotas", new ResourceSpec("sys_tenant_quota", "quota_id", "usage:view", "quota:manage")),
            Map.entry("approvals", new ResourceSpec("sys_approval", "approval_id", "approval:view", "sys:approval:handle")),
            Map.entry("approval-nodes", new ResourceSpec("sys_approval_node", "node_id", "approval:view", "sys:approval:handle")),
            Map.entry("tool-grants", new ResourceSpec("sys_tool_grant", "grant_id", "tool:grant", "tool:grant")),
            Map.entry("export-logs", new ResourceSpec("sys_export_log", "log_id", "audit:log:query", "export:data")),
            Map.entry("bills", new ResourceSpec("sys_bill", "bill_id", "usage:bill:view", "budget:manage")),
            Map.entry("changes", new ResourceSpec("sys_change_record", "change_id", "change:manage", "change:manage")),
            Map.entry("webhooks", new ResourceSpec("sys_webhook", "webhook_id", "integration:manage", "integration:manage")),
            Map.entry("oauth-clients", new ResourceSpec("sys_oauth_client", "client_id", "integration:manage", "integration:manage")),
            Map.entry("dicts", new ResourceSpec("sys_dict", "dict_id", "sys:dict:manage", "sys:dict:manage")),
            Map.entry("lifecycle-policies", new ResourceSpec("sys_lifecycle_policy", "policy_id", "lifecycle:manage", "lifecycle:manage")),
            Map.entry("dr-plans", new ResourceSpec("sys_dr_plan", "plan_id", "dr:manage", "dr:manage")),
            Map.entry("compliance-items", new ResourceSpec("sys_compliance_item", "item_id", "compliance:view", "compliance:view")),
            Map.entry("apps", new ResourceSpec("agt_app", "app_id", "agent:app:list", "agent:app:edit")),
            Map.entry("app-tools", new ResourceSpec("agt_app_tool", "id", "agent:app:list", "agent:app:edit")),
            Map.entry("messages", new ResourceSpec("agt_message", "msg_id", "monitor:run:view", "monitor:run:view")),
            Map.entry("token-usage", new ResourceSpec("agt_token_usage", "usage_id", "usage:view", "usage:view")),
            Map.entry("tool-logs", new ResourceSpec("agt_tool_invoke_log", "log_id", "monitor:run:view", "monitor:run:view")),
            Map.entry("app-versions", new ResourceSpec("agt_app_version", "version_id", "agent:app:list", "agent:app:edit")),
            Map.entry("prompt-templates", new ResourceSpec("agt_prompt_template", "template_id", "prompt:manage", "prompt:manage")),
            Map.entry("prompt-versions", new ResourceSpec("agt_prompt_version", "version_id", "prompt:manage", "prompt:manage")),
            Map.entry("prompt-fragments", new ResourceSpec("agt_prompt_fragment", "fragment_id", "prompt:manage", "prompt:manage")),
            Map.entry("prompt-experiments", new ResourceSpec("agt_prompt_abtest", "experiment_id", "prompt:manage", "prompt:manage")),
            Map.entry("mcp-servers", new ResourceSpec("agt_mcp_server", "server_id", "tool:manage", "tool:manage")),
            Map.entry("tools", new ResourceSpec("agt_tool", "tool_id", "tool:manage", "tool:manage")),
            Map.entry("sessions", new ResourceSpec("agt_session", "session_id", "monitor:run:view", "monitor:run:view")),
            Map.entry("runs", new ResourceSpec("agt_run", "run_id", "monitor:run:view", "monitor:run:view")),
            Map.entry("workflow-tasks", new ResourceSpec("agt_workflow_task", "task_id", "monitor:run:view", "monitor:run:view")),
            Map.entry("memories", new ResourceSpec("agt_memory", "memory_id", "memory:view", "memory:clear")),
            Map.entry("datasets", new ResourceSpec("kb_dataset", "dataset_id", "kb:manage", "kb:manage")),
            Map.entry("documents", new ResourceSpec("kb_document", "doc_id", "kb:manage", "kb:doc:upload")),
            Map.entry("chunks", new ResourceSpec("kb_chunk", "chunk_id", "kb:manage", "kb:manage")),
            Map.entry("archive-logs", new ResourceSpec("kb_archive_log", "archive_id", "lifecycle:manage", "lifecycle:manage")),
            Map.entry("models", new ResourceSpec("agt_model_config", "model_id", "model:manage", "model:manage")),
            Map.entry("model-routes", new ResourceSpec("agt_model_route", "route_id", "model:manage", "model:manage")),
            Map.entry("eval-cases", new ResourceSpec("agt_eval_case", "case_id", "eval:view", "eval:run:create")),
            Map.entry("eval-runs", new ResourceSpec("agt_eval_run", "eval_run_id", "eval:view", "eval:run:create")),
            Map.entry("eval-results", new ResourceSpec("agt_eval_result", "result_id", "eval:view", "eval:view")),
            Map.entry("risk-rules", new ResourceSpec("agt_risk_rule", "rule_id", "risk:rule:manage", "risk:rule:manage")),
            Map.entry("risk-hits", new ResourceSpec("agt_risk_hit", "hit_id", "risk:hit:view", "risk:rule:manage"))
    );

    /** 返回不可变注册表，防止运行时修改数据边界。 */
    @Override
    public Map<String, ResourceSpec> resources() {
        return SPECS;
    }
}
