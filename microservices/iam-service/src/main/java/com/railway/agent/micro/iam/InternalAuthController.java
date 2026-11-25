package com.railway.agent.micro.iam;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 网关使用签名系统身份查询持久会话，浏览器不能直接访问内部端点。 */
@RestController
@RequestMapping("/internal/auth")
public class InternalAuthController {
    /** IAM 内部应用服务。 */
    private final InternalAuthService service;

    /** 注入应用服务。 */
    public InternalAuthController(InternalAuthService service) {
        this.service = service;
    }

    @PostMapping("/resolve")
    public ApiResponse<AuthUser> resolve(@RequestBody ResolveRequest request) {
        return ApiResponse.ok(service.resolve(request.token()));
    }

    @GetMapping("/metrics")
    public ApiResponse<Map<String, Object>> metrics(@AuthenticationPrincipal AuthUser user, @RequestParam long tenantId) {
        return ApiResponse.ok(service.metrics(user, tenantId));
    }

    /** MCP 总线使用签名身份检查生效中的临时工具授权。 */
    @PostMapping("/tool-grant/check")
    public ApiResponse<Boolean> toolGrant(@AuthenticationPrincipal AuthUser user, @RequestBody ToolGrantRequest request) {
        return ApiResponse.ok(service.toolGrant(user, request.toolCode()));
    }

    /** 持久会话解析请求。 */
    public record ResolveRequest(String token) {}

    /** 临时工具授权检查请求。 */
    public record ToolGrantRequest(String toolCode) {}
}
