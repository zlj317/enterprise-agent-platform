package com.railway.agent.micro;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.ApiResponse;
import com.railway.agent.common.CurrentUserContext;
import com.railway.agent.common.TraceContext;
import com.railway.agent.security.AuthUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

/** 在领域服务边界恢复网关签名身份，并拒绝伪造、过期和重放的内部请求。 */
public class InternalIdentityFilter extends OncePerRequestFilter {
    private final InternalHmac hmac;
    private final ObjectMapper objectMapper;
    private final List<String> publicPaths;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public InternalIdentityFilter(InternalHmac hmac, ObjectMapper objectMapper, List<String> publicPaths) {
        this.hmac = hmac;
        this.objectMapper = objectMapper;
        this.publicPaths = publicPaths;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        // 健康检查与指标抓取不携带用户签名；CORS 预检同样必须在身份过滤器之前通过。
        return request.getMethod().equals("OPTIONS")
                || path.equals("/actuator/health")
                || path.startsWith("/actuator/health/")
                || path.equals("/actuator/prometheus")
                || path.equals("/error")
                || publicPaths.stream().anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            AuthUser user = hmac.verify(request);
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(user, null, List.of());
            SecurityContextHolder.getContext().setAuthentication(authentication);
            CurrentUserContext.set(user);
            TraceContext.set(request.getHeader(InternalHeaders.TRACE_ID));
            chain.doFilter(request, response);
        } catch (ApiException ex) {
            SecurityContextHolder.clearContext();
            response.setStatus(ex.getCode());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(ex.getCode(), ex.getMessage()));
        } finally {
            CurrentUserContext.clear();
            TraceContext.clear();
            SecurityContextHolder.clearContext();
        }
    }
}
