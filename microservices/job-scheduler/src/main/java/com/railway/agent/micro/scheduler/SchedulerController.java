package com.railway.agent.micro.scheduler;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.security.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 运维和验收使用的签名调度指标接口。 */
@RestController
public class SchedulerController {
    /** 调度指标应用服务。 */
    private final SchedulerService service;

    /** 注入应用服务。 */
    public SchedulerController(SchedulerService service) {
        this.service = service;
    }

    @GetMapping("/internal/scheduler/metrics")
    public ApiResponse<Map<String, Object>> metrics(@AuthenticationPrincipal AuthUser user,
            @RequestParam long tenantId) {
        return ApiResponse.ok(service.metrics(user, tenantId));
    }
}
