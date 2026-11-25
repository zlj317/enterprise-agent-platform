package com.railway.agent.micro;

import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.PageResult;
import com.railway.agent.common.resource.ResourceService;
import com.railway.agent.security.AuthUser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 微服务版通用资源 HTTP 适配器。
 *
 * <p>各服务通过 {@link ResourceRegistry} 注册自己拥有的资源，共享 Service 拒绝未注册键。
 * Controller 只保留 HTTP 映射和统一响应，不直接访问 JDBC。</p>
 */
@ConditionalOnProperty(prefix = "app.features", name = "resource", havingValue = "true")
@RestController
@RequestMapping("/api/v1/resources")
public class ResourceController {
    /** 共享资源应用服务。 */
    private final ResourceService resources;

    /** 注入共享服务。 */
    public ResourceController(ResourceService resources) {
        this.resources = resources;
    }

    /** 分页列表接口。 */
    @GetMapping("/{resource}")
    public ApiResponse<PageResult<Map<String, Object>>> list(@AuthenticationPrincipal AuthUser user,
            @PathVariable String resource, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(resources.list(user, resource, page, size));
    }

    /** 单记录详情接口。 */
    @GetMapping("/{resource}/{id}")
    public ApiResponse<Map<String, Object>> get(@AuthenticationPrincipal AuthUser user,
            @PathVariable String resource, @PathVariable long id) {
        return ApiResponse.ok(resources.get(user, resource, id));
    }

    /** 新建资源接口。 */
    @PostMapping("/{resource}")
    public ApiResponse<Map<String, Object>> create(@AuthenticationPrincipal AuthUser user, @PathVariable String resource,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(resources.create(user, resource, body, key));
    }

    /** 更新资源接口。 */
    @PutMapping("/{resource}/{id}")
    public ApiResponse<Map<String, Object>> update(@AuthenticationPrincipal AuthUser user, @PathVariable String resource,
            @PathVariable long id, @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(resources.update(user, resource, id, body, key));
    }

    /** 软删除资源接口。 */
    @DeleteMapping("/{resource}/{id}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthUser user, @PathVariable String resource,
            @PathVariable long id, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        resources.delete(user, resource, id, key);
        return ApiResponse.ok("Deleted", null);
    }
}
