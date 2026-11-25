package com.railway.agent.micro.audit;

import com.railway.agent.common.PageRequest;
import com.railway.agent.common.PageResult;
import com.railway.agent.micro.SignedInternalClient;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import com.railway.agent.service.RiskService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 审计查询、导出、风控测试和治理报表的应用服务。 */
@Service
public class AuditQueryService {
    /** 单次导出最大行数，防止无界内存占用。 */
    private final int exportMaxRows;
    /** 审计与合规数据访问。 */
    private final AuditQueryRepository repository;
    /** 公共接口动作授权。 */
    private final PermissionService permissions;
    /** 审计写入和完整性校验。 */
    private final AuditService audit;
    /** 风控规则测试。 */
    private final RiskService risk;
    /** 跨领域治理数据客户端。 */
    private final SignedInternalClient internal;

    /** 注入协作者和导出上限配置。 */
    public AuditQueryService(AuditQueryRepository repository, PermissionService permissions, AuditService audit,
                             RiskService risk, SignedInternalClient internal,
                             @Value("${app.audit.export-max-rows:50000}") int exportMaxRows) {
        this.repository = repository;
        this.permissions = permissions;
        this.audit = audit;
        this.risk = risk;
        this.internal = internal;
        this.exportMaxRows = Math.max(exportMaxRows, 1);
    }

    /** 校验审计查询权限并返回统一分页模型。 */
    public PageResult<Map<String, Object>> audit(AuthUser user, String action, Long userId,
                                                 String resourceType, int page, int size) {
        permissions.require(user, "audit:log:query");
        PageRequest request = PageRequest.normalize(page, size, 500);
        return repository.page(user.tenantId(), action, userId, resourceType, request);
    }

    /** 校验权限后验证审计哈希链。 */
    public Map<String, Object> verify(AuthUser user) {
        permissions.require(user, "audit:log:query");
        return audit.verify(user.tenantId());
    }

    /** 生成带 BOM 的 CSV，记录导出水印并返回下载内容。 */
    public AuditExport export(AuthUser user) {
        permissions.require(user, "audit:log:export");
        List<Map<String, Object>> rows = repository.exportRows(user.tenantId(), exportMaxRows);
        StringBuilder csv = new StringBuilder("log_id,user_id,action,resource_type,resource_id,source,ip,create_time,prev_hash,cur_hash\r\n");
        for (Map<String, Object> row : rows) {
            csv.append(csv(row.get("log_id"))).append(',').append(csv(row.get("user_id"))).append(',')
                    .append(csv(row.get("action"))).append(',').append(csv(row.get("resource_type"))).append(',')
                    .append(csv(row.get("resource_id"))).append(',').append(csv(row.get("source"))).append(',')
                    .append(csv(row.get("ip"))).append(',').append(csv(row.get("create_time"))).append(',')
                    .append(csv(row.get("prev_hash"))).append(',').append(csv(row.get("cur_hash"))).append("\r\n");
        }
        String watermark = "AUDIT-" + user.tenantId() + "-" + System.currentTimeMillis();
        String fileName = "audit-" + LocalDate.now() + ".csv";
        internal.post("resource-quota", "/internal/exports", Map.of(
                "tenantId", user.tenantId(), "userId", user.userId(), "resourceType", "AUDIT",
                "watermark", watermark, "fileName", fileName), Void.class);
        audit.record(user, "AUDIT_EXPORT", "AUDIT", watermark, Map.of("rows", rows.size()));
        return new AuditExport(("\ufeff" + csv).getBytes(StandardCharsets.UTF_8), fileName);
    }

    /** 校验风控规则管理权限后执行测试。 */
    public Map<String, Object> testRisk(AuthUser user, String pattern, String action, String content) {
        permissions.require(user, "risk:rule:manage");
        return risk.testRule(pattern, action, content);
    }

    /** 汇总本地合规数据与跨服务评测、恢复和用量指标。 */
    public Map<String, Object> report(AuthUser user) {
        permissions.require(user, "report:view");
        Map<String, Object> evaluation = internal.getMap("agent-core",
                "/internal/evaluations/summary?tenantId=" + user.tenantId());
        Map<String, Object> counts = Map.of("riskHits", repository.riskHits(user.tenantId()),
                "evalScore", evaluation.getOrDefault("avgScore", 0));
        List<Map<String, Object>> compliance = repository.compliance(user.tenantId());
        Map<String, Object> recovery = internal.getMap("resource-quota",
                "/internal/governance/summary?tenantId=" + user.tenantId());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dr = (List<Map<String, Object>>) recovery.getOrDefault("disasterRecovery", List.of());
        Map<String, Object> usage = internal.getMap("resource-quota",
                "/internal/quota/usage?days=30&tenantId=" + user.tenantId());
        return Map.of("counts", counts, "compliance", compliance, "disasterRecovery", dr, "usage", usage);
    }

    /** CSV 单元格统一加引号并转义内部引号，避免公式或分隔符破坏文件结构。 */
    private String csv(Object value) {
        return "\"" + String.valueOf(value == null ? "" : value).replace("\"", "\"\"") + "\"";
    }

    /** 导出文件内容与下载文件名。 */
    public record AuditExport(byte[] content, String fileName) {}
}
