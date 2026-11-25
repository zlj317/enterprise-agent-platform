package com.railway.agent.api;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import com.railway.agent.service.DashboardService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 当前租户的只读仪表盘 HTTP 接口。
 *
 * <p>控制器只负责路由和认证主体传递；权限、聚合查询与业务计算位于 DashboardService。</p>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
    /** 仪表盘应用服务。 */
    private final DashboardService dashboardService;

    /** 注入仪表盘应用服务。 */
    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /**
     * 返回核心指标、趋势用量、应用排行、告警和当前配额。
     *
     * <p>租户身份来自认证主体，接口不接受客户端传入 tenantId。</p>
     */
    @GetMapping
    public ApiResponse<Map<String, Object>> dashboard(@AuthenticationPrincipal AuthUser user) {
        return ApiResponse.ok(dashboardService.dashboard(user));
    }
}
