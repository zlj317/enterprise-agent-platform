package com.railway.agent.micro.agent;

import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** Agent 核心只注册自身拥有的应用、会话、提示词、记忆和评测资源。 */
@Component
public class AgentResourceRegistry implements ResourceRegistry {
    @Override public String serviceName() { return "agent-core"; }
    @Override public Map<String, ResourceSpec> resources() {
        Map<String, ResourceSpec> specs = new LinkedHashMap<>();
        specs.put("apps", new ResourceSpec("agt_app", "app_id", "agent:app:list", "agent:app:edit"));
        specs.put("app-tools", new ResourceSpec("agt_app_tool", "id", "agent:app:list", "agent:app:edit"));
        specs.put("messages", new ResourceSpec("agt_message", "msg_id", "monitor:run:view", "monitor:run:view"));
        specs.put("app-versions", new ResourceSpec("agt_app_version", "version_id", "agent:app:list", "agent:app:edit"));
        specs.put("sessions", new ResourceSpec("agt_session", "session_id", "monitor:run:view", "monitor:run:view"));
        specs.put("runs", new ResourceSpec("agt_run", "run_id", "monitor:run:view", "monitor:run:view"));
        specs.put("memories", new ResourceSpec("agt_memory", "memory_id", "memory:view", "memory:clear"));
        specs.put("prompt-templates", new ResourceSpec("agt_prompt_template", "template_id", "prompt:manage", "prompt:manage"));
        specs.put("prompt-versions", new ResourceSpec("agt_prompt_version", "version_id", "prompt:manage", "prompt:manage"));
        specs.put("prompt-fragments", new ResourceSpec("agt_prompt_fragment", "fragment_id", "prompt:manage", "prompt:manage"));
        specs.put("prompt-experiments", new ResourceSpec("agt_prompt_abtest", "experiment_id", "prompt:manage", "prompt:manage"));
        specs.put("eval-cases", new ResourceSpec("agt_eval_case", "case_id", "eval:view", "eval:run:create"));
        specs.put("eval-runs", new ResourceSpec("agt_eval_run", "eval_run_id", "eval:view", "eval:run:create"));
        specs.put("eval-results", new ResourceSpec("agt_eval_result", "result_id", "eval:view", "eval:view"));
        return specs;
    }
}
