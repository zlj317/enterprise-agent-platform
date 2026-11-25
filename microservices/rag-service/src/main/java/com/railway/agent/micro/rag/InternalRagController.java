package com.railway.agent.micro.rag;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** Agent 运行时检索和配额服务生命周期清理使用的签名内部接口。 */
@RestController
public class InternalRagController {
    /** RAG 内部应用服务。 */
    private final InternalRagService service;

    /** 注入应用服务，控制器仅保留路由和响应封装。 */
    public InternalRagController(InternalRagService service) {
        this.service = service;
    }

    @PostMapping("/internal/knowledge/retrieve")
    public ApiResponse<Map<String, Object>> retrieve(@AuthenticationPrincipal AuthUser user,
            @RequestBody RetrieveRequest request) {
        return ApiResponse.ok(service.retrieve(user, request.tenantId(), request.app(),
                request.question(), request.topK()));
    }

    @PostMapping("/internal/lifecycle/purge")
    public ApiResponse<Map<String, Object>> purge(@AuthenticationPrincipal AuthUser user,
            @RequestBody PurgeRequest request) {
        return ApiResponse.ok(service.purge(user, request.tenantId(), request.resourceType(), request.before()));
    }

    @GetMapping("/internal/metrics")
    public ApiResponse<Map<String, Object>> metrics(@AuthenticationPrincipal AuthUser user, @RequestParam long tenantId) {
        return ApiResponse.ok(service.metrics(user, tenantId));
    }

    public record RetrieveRequest(long tenantId, Map<String, Object> app, String question, int topK) {}
    public record PurgeRequest(long tenantId, String resourceType, String before) {}

    @Component
    public static class RagResourceRegistry implements ResourceRegistry {
        @Override public String serviceName() { return "rag-service"; }
        @Override public Map<String, ResourceSpec> resources() {
            Map<String, ResourceSpec> specs = new LinkedHashMap<>();
            specs.put("datasets", new ResourceSpec("kb_dataset", "dataset_id", "kb:manage", "kb:manage"));
            specs.put("documents", new ResourceSpec("kb_document", "doc_id", "kb:manage", "kb:doc:upload"));
            specs.put("chunks", new ResourceSpec("kb_chunk", "chunk_id", "kb:manage", "kb:manage"));
            specs.put("workflow-tasks", new ResourceSpec("agt_workflow_task", "task_id", "monitor:run:view", "monitor:run:view"));
            return specs;
        }
    }
}
