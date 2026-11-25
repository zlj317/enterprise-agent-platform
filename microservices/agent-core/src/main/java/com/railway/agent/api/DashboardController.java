package com.railway.agent.api;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 当前租户的仪表盘聚合；跨领域指标只通过签名内部 API 获取。 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
    /** 仪表盘聚合应用服务。 */
    private final DashboardService service;

    /** 注入应用服务，控制器只保留统一响应封装。 */
    public DashboardController(DashboardService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> dashboard(@AuthenticationPrincipal AuthUser user) {
        return ApiResponse.ok(service.dashboard(user));
    }
}
