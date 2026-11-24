package com.railway.agent.security;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 无状态 Bearer Token 过滤器。
 * 同时建立 Spring Security 和线程级身份，校验可选租户请求头，并在结束后清理上下文。
 */
@Component
public class AuthFilter extends OncePerRequestFilter {
    /** 解析不透明 Token，并检查会话过期和用户状态。 */
    private final AuthService authService;

    /** 注入会话服务。 */
    public AuthFilter(AuthService authService) {
        this.authService = authService;
    }

    /** 除非路径明确公开，否则对每个请求执行认证。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        TraceContext.set(request.getHeader("X-Trace-Id"));
        String path = request.getRequestURI();
        boolean publicPath = path.equals("/api/v1/auth/tenants") || path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/sso")
                || path.equals("/api/v1/auth/oauth/token")
                || path.startsWith("/api/v1/files/") || path.equals("/actuator/health")
                || path.startsWith("/v3/api-docs") || path.startsWith("/swagger-ui");
        try {
            if (!publicPath) {
                String authorization = request.getHeader("Authorization");
                if (authorization == null || !authorization.startsWith("Bearer ")) {
                    throw ApiException.unauthorized("Authentication required");
                }
                AuthUser user = authService.resolve(authorization.substring(7));
                if (user == null) {
                    throw ApiException.unauthorized("Session expired. Please sign in again.");
                }
                String tenantHeader = request.getHeader("X-Tenant-Id");
                if (tenantHeader != null && !tenantHeader.isBlank()) {
                    try {
                        // 客户端不能仅通过修改请求头就切换到其他租户。
                        if (Long.parseLong(tenantHeader) != user.tenantId()) {
                            throw ApiException.forbidden("Tenant isolation violation");
                        }
                    } catch (NumberFormatException ex) {
                        throw ApiException.badRequest("Invalid tenant header");
                    }
                }
                var authorities = user.permissions().stream().map(SimpleGrantedAuthority::new).toList();
                var authentication = new UsernamePasswordAuthenticationToken(user, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
                com.railway.agent.common.CurrentUserContext.set(user);
            }
            chain.doFilter(request, response);
        } catch (ApiException ex) {
            SecurityContextHolder.clearContext();
            response.setStatus(ex.getCode());
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":" + ex.getCode() + ",\"message\":\"" + ex.getMessage().replace("\"", "'") + "\"}");
        } finally {
            // Servlet 线程会被复用，身份或追踪状态泄漏会造成跨请求串号。
            SecurityContextHolder.clearContext();
            com.railway.agent.common.CurrentUserContext.clear();
            TraceContext.clear();
        }
    }
}
