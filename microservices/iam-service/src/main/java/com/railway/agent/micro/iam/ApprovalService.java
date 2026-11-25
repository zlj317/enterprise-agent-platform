package com.railway.agent.micro.iam;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.IdempotencyKeys;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;

/** 审批决定及通过后的工具授权副作用。 */
@Service
public class ApprovalService {
    /** 审批数据访问。 */
    private final ApprovalRepository repository;
    /** 审批处理权限。 */
    private final PermissionService permissions;
    /** 审计记录。 */
    private final AuditService audit;
    /** 写操作重放保护。 */
    private final IdempotencyService idempotency;
    /** 临时工具授权有效天数，由部署配置控制。 */
    private final int grantDays;

    /** 注入协作者和业务配置。 */
    public ApprovalService(ApprovalRepository repository, PermissionService permissions, AuditService audit,
                           IdempotencyService idempotency,
                           @Value("${app.approval.temporary-grant-days:7}") int grantDays) {
        this.repository = repository;
        this.permissions = permissions;
        this.audit = audit;
        this.idempotency = idempotency;
        this.grantDays = Math.max(grantDays, 1);
    }

    /** 校验权限和幂等键后原子处理审批。 */
    @Transactional
    public Map<String, Object> decide(AuthUser user, long approvalId, String action, String comment, String key) {
        permissions.require(user, "sys:approval:handle");
        String safeKey = IdempotencyKeys.require(key);
        return idempotency.execute(user.userId() + ":approval:" + approvalId + ":" + safeKey,
                () -> handle(user, approvalId, action, comment));
    }

    /** 执行状态流转、节点更新、工具授权和审计。 */
    private Map<String, Object> handle(AuthUser user, long approvalId, String action, String comment) {
        Map<String, Object> approval = repository.find(approvalId, user.tenantId());
        if (approval == null) {
            throw ApiException.notFound("Approval not found");
        }
        if (!"PENDING".equals(approval.get("state"))) {
            throw ApiException.conflict("Approval has already been processed");
        }
        if (!"APPROVE".equalsIgnoreCase(action) && !"REJECT".equalsIgnoreCase(action)) {
            throw ApiException.badRequest("Approval action must be APPROVE or REJECT");
        }
        String normalized = "APPROVE".equalsIgnoreCase(action) ? "APPROVED" : "REJECTED";
        LocalDateTime now = LocalDateTime.now();
        repository.updateDecision(approvalId, user.tenantId(), normalized, now);
        repository.updatePendingNode(approvalId, user.tenantId(), action.toUpperCase(Locale.ROOT), comment, now);
        if ("APPROVED".equals(normalized) && "TOOL_GRANT".equals(approval.get("biz_type"))) {
            repository.insertToolGrant(user.tenantId(), ((Number) approval.get("applicant_id")).longValue(),
                    String.valueOf(approval.get("target_id")), approvalId, user.userId(), now, now.plusDays(grantDays));
        }
        audit.record(user, "APPROVAL_" + normalized, "APPROVAL", String.valueOf(approvalId),
                Map.of("comment", comment == null ? "" : comment));
        return repository.find(approvalId, user.tenantId());
    }
}
