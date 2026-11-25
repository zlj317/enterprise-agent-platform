package com.railway.agent.micro;

import com.railway.agent.common.CurrentUserContext;
import com.railway.agent.security.AuthUser;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.net.URI;

/** Feign 请求拦截器；与 JDK 内部客户端共享同一签名和身份传播契约。 */
@Component
public class InternalRequestInterceptor implements RequestInterceptor {
    private final InternalHmac hmac;

    public InternalRequestInterceptor(InternalHmac hmac) {
        this.hmac = hmac;
    }

    @Override
    public void apply(RequestTemplate template) {
        AuthUser user = CurrentUserContext.get();
        if (user == null) {
            user = hmac.systemUser(0);
        }
        String method = template.method();
        URI uri = URI.create(template.url());
        String path = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        HttpHeaders headers = hmac.sign(user, method, path);
        headers.forEach((name, values) -> template.header(name, values.toArray(String[]::new)));
        template.header(InternalHeaders.TRACE_ID, com.railway.agent.common.TraceContext.current());
    }
}
