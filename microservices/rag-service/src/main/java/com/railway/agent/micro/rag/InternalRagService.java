package com.railway.agent.micro.rag;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.DateTimeParser;
import com.railway.agent.common.TenantGuard;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.KnowledgeService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * RAG 内部检索、生命周期清理和指标查询服务。
 *
 * <p>内部租户一律来自签名身份；清理操作在事务中完成，非法资源类型在写数据库前拒绝。</p>
 */
@Service
public class InternalRagService {
    /** 运行时知识检索能力。 */
    private final KnowledgeService knowledge;
    /** 生命周期和指标数据访问。 */
    private final RagLifecycleRepository repository;

    /** 注入检索服务和数据访问层。 */
    public InternalRagService(KnowledgeService knowledge, RagLifecycleRepository repository) {
        this.knowledge = knowledge;
        this.repository = repository;
    }

    /** 校验租户后执行 Agent 运行时检索。 */
    public Map<String, Object> retrieve(AuthUser user, long tenantId, Map<String, Object> app,
                                        String question, int topK) {
        TenantGuard.requireSameTenant(user, tenantId, "RAG");
        return knowledge.retrieveForRun(user, app, question, topK);
    }

    /** 校验资源类型并原子清理过期文档及其分块。 */
    @Transactional
    public Map<String, Object> purge(AuthUser user, long tenantId, String resourceType, String before) {
        TenantGuard.requireSameTenant(user, tenantId, "RAG");
        if (!"DOCUMENT".equals(resourceType)) {
            throw ApiException.badRequest("Unsupported RAG resource type");
        }
        LocalDateTime cutoff = DateTimeParser.local(before, "before");
        int affected = repository.purgeDocuments(user.tenantId(), cutoff);
        return Map.of("affected", affected);
    }

    /** 返回租户内正在运行的知识任务数。 */
    public Map<String, Object> metrics(AuthUser user, long tenantId) {
        TenantGuard.requireSameTenant(user, tenantId, "RAG");
        return Map.of("runningTasks", repository.runningTasks(user.tenantId()));
    }
}
