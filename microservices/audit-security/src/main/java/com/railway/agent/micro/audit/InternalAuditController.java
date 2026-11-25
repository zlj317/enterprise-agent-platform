package com.railway.agent.micro.audit;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 接收其他服务的签名审计事件；租户必须与签名身份一致。 */
@RestController
@RequestMapping("/internal/audit")
public class InternalAuditController {
    /** 内部审计应用服务。 */
    private final InternalAuditService service;

    /** 注入应用服务，事务边界由 Service 承担。 */
    public InternalAuditController(InternalAuditService service) {
        this.service = service;
    }

    @PostMapping("/records")
    public ApiResponse<Void> record(@AuthenticationPrincipal AuthUser user, @RequestBody RecordRequest request) {
        service.record(user, request.eventId(), request.tenantId(), request.userId(), request.action(),
                request.resourceType(), request.resourceId(), request.detail(), request.source());
        return ApiResponse.ok(null);
    }

    @GetMapping("/verify")
    public ApiResponse<Map<String, Object>> verify(@AuthenticationPrincipal AuthUser user, @RequestParam long tenantId) {
        return ApiResponse.ok(service.verify(user, tenantId));
    }

    public record RecordRequest(long eventId, long tenantId, long userId, String action, String resourceType,
                                String resourceId, Map<String, Object> detail, String source) {}
}
