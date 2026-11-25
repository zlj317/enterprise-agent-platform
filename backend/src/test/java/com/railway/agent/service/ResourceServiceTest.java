package com.railway.agent.service;

import com.railway.agent.api.MonolithResourceRegistry;
import com.railway.agent.common.ApiException;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.JdbcRepository;
import com.railway.agent.common.PageResult;
import com.railway.agent.common.resource.ResourceService;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import com.railway.agent.security.PlatformPasswordEncoder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** 共享资源服务的清洗、密钥、租户字段和分页脱敏测试。 */
@ExtendWith(MockitoExtension.class)
class ResourceServiceTest {
    /** 模拟数据库，仅用于构造仓库 spy。 */
    @Mock
    private JdbcTemplate jdbc;
    /** 模拟授权，让用例聚焦输入清洗。 */
    @Mock
    private PermissionService permissions;
    /** 模拟审计，避免测试依赖审计表。 */
    @Mock
    private AuditService audit;
    /** 被测共享服务。 */
    private ResourceService resources;
    /** 捕获传给仓库的安全参数。 */
    private JdbcRepository repository;
    /** 真实 BCrypt 编码器。 */
    private final PlatformPasswordEncoder passwordEncoder = new PlatformPasswordEncoder();
    /** 固定租户的合成管理员。 */
    private final AuthUser user = new AuthUser(4001L, 1001L, "admin", "Administrator",
            "SUPER_ADMIN", List.of(), Instant.now().plusSeconds(3600));

    /** 每个用例重建服务、仓库和幂等缓存。 */
    @BeforeEach
    void setUp() {
        repository = spy(new JdbcRepository(jdbc));
        resources = new ResourceService(List.of(new MonolithResourceRegistry()), repository, permissions, audit,
                new IdempotencyService(), JsonMapper.builder().build(), passwordEncoder);
    }

    /** 密码先哈希再入库，响应始终遮蔽。 */
    @Test
    @SuppressWarnings("unchecked")
    void createEncodesSecretsAndMasksThemInResponses() {
        doAnswer(invocation -> {
            Map<String, Object> values = new LinkedHashMap<>(invocation.getArgument(3));
            values.put("userId", 9007199254740993L);
            return values;
        }).when(repository).insert(eq("sys_user"), eq("user_id"), eq(1001L), anyMap());

        Map<String, Object> result = resources.create(user, "users", Map.of(
                "username", "smoke-user", "password", "Initial@123", "display_name", "Smoke User"), "create-user");

        ArgumentCaptor<Map<String, Object>> values = ArgumentCaptor.forClass(Map.class);
        verify(repository).insert(eq("sys_user"), eq("user_id"), eq(1001L), values.capture());
        String encoded = String.valueOf(values.getValue().get("password"));
        assertThat(passwordEncoder.matches("Initial@123", encoded)).isTrue();
        assertThat(encoded).isNotEqualTo("Initial@123");
        assertThat(result.get("password")).isEqualTo("********");
        assertThat(result.get("display_name")).isEqualTo("Smoke User");
        assertThat(result.get("user_id")).isEqualTo(9007199254740993L);
    }

    /** 空值和掩码不会覆盖已有凭据。 */
    @Test
    @SuppressWarnings("unchecked")
    void updatePreservesSecretsWhenValuesAreBlankOrMasked() {
        doAnswer(invocation -> new LinkedHashMap<>(invocation.getArgument(4)))
                .when(repository).update(eq("sys_oauth_client"), eq("client_id"), eq(22001L), eq(1001L), anyMap());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_name", "Updated client");
        body.put("client_secret", "********");
        body.put("secret", "   ");
        body.put("api_key_ref", "");

        Map<String, Object> result = resources.update(user, "oauth-clients", 22001L, body, "update-client");

        ArgumentCaptor<Map<String, Object>> values = ArgumentCaptor.forClass(Map.class);
        verify(repository).update(eq("sys_oauth_client"), eq("client_id"), eq(22001L), eq(1001L), values.capture());
        assertThat(values.getValue()).containsEntry("clientName", "Updated client");
        assertThat(values.getValue()).doesNotContainKeys("clientSecret", "secret", "apiKeyRef");
        assertThat(result.get("client_name")).isEqualTo("Updated client");
    }

    /** 保留字段在写入前拒绝。 */
    @Test
    void rejectsReservedFieldsBeforeWriting() {
        assertThatThrownBy(() -> resources.create(user, "users",
                Map.of("username", "smoke-user", "tenant_id", 1002), "reserved-field"))
                .isInstanceOf(ApiException.class).hasMessageContaining("Reserved field");
        verifyNoInteractions(repository);
    }

    /** 主键不可修改，规范化重名列不可写入。 */
    @Test
    void rejectsPrimaryKeyChangesAndDuplicateNormalizedFields() {
        assertThatThrownBy(() -> resources.update(user, "prompt-templates", 9201L,
                Map.of("template_id", 9202L), "change-id"))
                .isInstanceOf(ApiException.class).hasMessageContaining("ID cannot be changed");
        assertThatThrownBy(() -> resources.create(user, "prompt-templates",
                Map.of("displayName", "one", "display_name", "two"), "duplicate-field"))
                .isInstanceOf(ApiException.class).hasMessageContaining("Duplicate resource field");
        verifyNoInteractions(repository);
    }

    /** 非法 ID、非字符串密钥和空幂等键均在持久化前失败。 */
    @Test
    void rejectsInvalidIdsNonStringSecretsAndMissingIdempotencyKeys() {
        assertThatThrownBy(() -> resources.create(user, "prompt-templates",
                Map.of("appId", "not-a-number"), "invalid-id"))
                .isInstanceOf(ApiException.class).hasMessageContaining("valid numeric ID");
        assertThatThrownBy(() -> resources.create(user, "oauth-clients",
                Map.of("clientSecret", 123), "invalid-secret"))
                .isInstanceOf(ApiException.class).hasMessageContaining("must be a string");
        assertThatThrownBy(() -> resources.create(user, "prompt-templates", Map.of("name", "test"), " "))
                .isInstanceOf(ApiException.class).hasMessageContaining("Idempotency-Key");
        verifyNoInteractions(repository);
    }

    /** 列表响应与详情响应统一脱敏。 */
    @Test
    void masksSecretsInListResponses() {
        doReturn(List.of(Map.of("webhookId", 21001L, "secret", "whsec_raw", "apiKeyRef", "key_raw")))
                .when(repository).list("sys_webhook", 1001L, 1, 20);
        doReturn(1L).when(repository).count("sys_webhook", 1001L);

        PageResult<Map<String, Object>> result = resources.list(user, "webhooks", 1, 20);
        Map<String, Object> record = result.records().get(0);
        assertThat(record.get("secret")).isEqualTo("********");
        assertThat(record.get("api_key_ref")).isEqualTo("********");
    }
}
