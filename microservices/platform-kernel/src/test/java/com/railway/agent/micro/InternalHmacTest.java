package com.railway.agent.micro;

import com.railway.agent.common.ApiException;
import com.railway.agent.security.AuthUser;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 内部 HMAC 身份、时间窗、重放与缓存边界的契约测试。 */
class InternalHmacTest {
    /** 与生产注入方式分离的固定测试密钥，长度满足非演示模式的最小约束。 */
    private static final String SECRET = "internal-hmac-unit-test-secret-0123456789";

    /** 每个测试创建独立实例，避免进程内 nonce 缓存造成用例间污染。 */
    private final InternalHmac hmac = new InternalHmac(SECRET, true, 300, 2, 300);

    /** 中文身份用于验证 HTTP 头编码与 HMAC 原文签名不会互相污染。 */
    private final AuthUser user = new AuthUser(4001L, 1001L, "admin", "平台管理员",
            "SUPER_ADMIN", List.of("agent:app:edit", "prompt:manage"), Instant.now().plusSeconds(300));

    /** Unicode 身份经 ASCII 安全头传输后必须完整还原，查询字符串也必须参与验签。 */
    @Test
    void signsAndVerifiesUnicodeIdentityWithQueryString() {
        HttpHeaders headers = hmac.sign(user, "GET", "/internal/agent?appId=8001");
        MockHttpServletRequest request = signedRequest(headers, "GET", "/internal/agent", "appId=8001");

        AuthUser verified = hmac.verify(request);

        assertThat(headers.getFirst(InternalHeaders.DISPLAY_NAME)).startsWith("v1.").doesNotContain("管理员");
        assertThat(verified.userId()).isEqualTo(4001L);
        assertThat(verified.tenantId()).isEqualTo(1001L);
        assertThat(verified.username()).isEqualTo("admin");
        assertThat(verified.displayName()).isEqualTo("平台管理员");
        assertThat(verified.roleCodes()).isEqualTo("SUPER_ADMIN");
        assertThat(verified.permissions()).containsExactly("agent:app:edit", "prompt:manage");
    }

    /** 无效签名不得提前占用 nonce，修正签名后的同一请求仍应通过。 */
    @Test
    void invalidSignatureDoesNotConsumeNonce() {
        HttpHeaders headers = hmac.sign(user, "POST", "/internal/evaluate");
        MockHttpServletRequest request = signedRequest(headers, "POST", "/internal/evaluate", null);
        String validSignature = request.getHeader(InternalHeaders.SIGNATURE);
        request.removeHeader(InternalHeaders.SIGNATURE);
        request.addHeader(InternalHeaders.SIGNATURE, "00".repeat(32));

        assertUnauthorized(() -> hmac.verify(request), "Invalid internal request signature");

        request.removeHeader(InternalHeaders.SIGNATURE);
        request.addHeader(InternalHeaders.SIGNATURE, validSignature);
        assertThat(hmac.verify(request).displayName()).isEqualTo("平台管理员");
    }

    /** 同一签名请求第二次到达时必须按重放拒绝。 */
    @Test
    void rejectsReplayedNonce() {
        MockHttpServletRequest request = signedRequest(hmac.sign(user, "GET", "/internal/runs"), "GET", "/internal/runs", null);
        assertThat(hmac.verify(request).userId()).isEqualTo(4001L);

        assertUnauthorized(() -> hmac.verify(request), "Internal request nonce has already been used");
    }

    /** 普通过期时间与极端 long 值都必须落在允许窗口之外，且不能靠算术溢出绕过。 */
    @Test
    void rejectsTimestampsOutsideWindowIncludingOverflowValue() {
        MockHttpServletRequest stale = signedRequest(hmac.sign(user, "GET", "/internal/runs"), "GET", "/internal/runs", null);
        stale.removeHeader(InternalHeaders.TIMESTAMP);
        stale.addHeader(InternalHeaders.TIMESTAMP, Long.toString(Instant.now().minusSeconds(301).getEpochSecond()));
        assertUnauthorized(() -> hmac.verify(stale), "Internal request timestamp is outside the allowed window");

        MockHttpServletRequest extreme = signedRequest(hmac.sign(user, "GET", "/internal/runs"), "GET", "/internal/runs", null);
        extreme.removeHeader(InternalHeaders.TIMESTAMP);
        extreme.addHeader(InternalHeaders.TIMESTAMP, Long.toString(Long.MIN_VALUE));
        assertUnauthorized(() -> hmac.verify(extreme), "Internal request timestamp is outside the allowed window");
    }

    /** 缓存达到硬上限后拒绝新 nonce，但已占用 nonce 仍优先返回重放认证错误。 */
    @Test
    void enforcesNonceCacheCapacity() {
        InternalHmac bounded = new InternalHmac(SECRET, true, 300, 1, 300);
        MockHttpServletRequest first = signedRequest(bounded.sign(user, "GET", "/internal/runs"), "GET", "/internal/runs", null);
        assertThat(bounded.verify(first).userId()).isEqualTo(4001L);
        assertUnauthorized(() -> bounded.verify(first), "Internal request nonce has already been used");

        MockHttpServletRequest second = signedRequest(bounded.sign(user, "GET", "/internal/runs"), "GET", "/internal/runs", null);
        assertThatThrownBy(() -> bounded.verify(second))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(503);
                    assertThat(exception).hasMessage("Internal nonce cache capacity exhausted");
                });
    }

    /** 将已签名头复制到 Servlet 测试请求，模拟真实网关到领域服务的传输边界。 */
    private MockHttpServletRequest signedRequest(HttpHeaders headers, String method, String path, String query) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setQueryString(query);
        headers.forEach((name, values) -> values.forEach(value -> request.addHeader(name, value)));
        return request;
    }

    /** 统一断言认证失败的 HTTP 语义与可诊断消息，避免只检查异常类型。 */
    private void assertUnauthorized(Runnable action, String message) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, exception -> {
            assertThat(exception.getCode()).isEqualTo(401);
            assertThat(exception).hasMessage(message);
        });
    }
}
