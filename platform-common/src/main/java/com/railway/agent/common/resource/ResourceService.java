package com.railway.agent.common.resource;

import com.railway.agent.common.ApiException;
import com.railway.agent.common.IdempotencyService;
import com.railway.agent.common.JdbcRepository;
import com.railway.agent.common.PageRequest;
import com.railway.agent.common.PageResult;
import com.railway.agent.security.AuditService;
import com.railway.agent.security.AuthUser;
import com.railway.agent.security.PermissionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 两套部署共用的通用资源应用服务。
 *
 * <p>集中处理资源解析、权限、幂等、审计、输入清洗、密钥编码和输出脱敏；所有 SQL 仍由
 * {@link JdbcRepository} 执行。Service 返回业务模型，不构造 HTTP {@code ApiResponse}。</p>
 */
@ConditionalOnProperty(prefix = "app.features", name = "resource", havingValue = "true")
@Service
public class ResourceService {
    /** 服务端管理的归属和审计字段，禁止客户端写入。 */
    private static final Set<String> RESERVED = Set.of("tenantId", "createTime", "updateTime", "createBy", "delFlag");
    /** 已知时间字段在绑定 JDBC 参数前规范化。 */
    private static final Set<String> TIME_FIELDS = Set.of("expireTime", "startTime", "endTime", "finishTime", "actionTime",
            "lastHeartbeat", "lastActiveTime", "lastLoginTime", "lockedUntil", "publishedTime", "lastRunTime", "nextRunTime",
            "lastDrillTime", "dueDate", "lastDeliveryTime", "lastUsedTime", "lastHitTime");
    /** 名称以 Id 结尾但保存不透明字符串的字段。 */
    private static final Set<String> NON_NUMERIC_IDS = Set.of("resourceId", "targetId", "traceId", "vectorId");
    /** 输入和输出都需要保护的敏感字段。 */
    private static final Set<String> SENSITIVE_FIELDS = Set.of("password", "clientSecret", "secret", "apiKeyRef");
    /** 数据库 snake_case 敏感列。 */
    private static final Set<String> SENSITIVE_KEYS = Set.of("password", "client_secret", "secret", "api_key_ref");
    /** 必须单向哈希后存储的凭据字段。 */
    private static final Map<String, String> ENCODED_SECRET_FIELDS = Map.of("sys_user", "password", "sys_oauth_client", "clientSecret");
    /** JSON 属性名只允许安全 ASCII 标识符。 */
    private static final Pattern SAFE_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)*$");
    /** 返回编辑器的固定掩码；原样回传表示保留原密钥。 */
    private static final String MASK = "********";
    /** 合并当前部署单元的资源注册表，并拒绝重复键。 */
    private final Map<String, ResourceSpec> specs = new HashMap<>();
    /** 租户级参数化 CRUD。 */
    private final JdbcRepository repository;
    /** 资源动作授权。 */
    private final PermissionService permissions;
    /** 写操作审计。 */
    private final AuditService audit;
    /** 写操作重放保护。 */
    private final IdempotencyService idempotency;
    /** JSON 字段序列化。 */
    private final ObjectMapper objectMapper;
    /** 密码和客户端密钥哈希。 */
    private final PasswordEncoder passwordEncoder;

    /** 注入注册表与通用协作者；重复资源键说明部署边界配置错误。 */
    public ResourceService(List<ResourceRegistry> registries, JdbcRepository repository, PermissionService permissions,
                           AuditService audit, IdempotencyService idempotency, ObjectMapper objectMapper,
                           PasswordEncoder passwordEncoder) {
        registries.forEach(registry -> registry.resources().forEach((key, spec) -> {
            if (specs.putIfAbsent(key, spec) != null) {
                throw new IllegalStateException("Duplicate resource registration: " + key);
            }
        }));
        this.repository = repository;
        this.permissions = permissions;
        this.audit = audit;
        this.idempotency = idempotency;
        this.objectMapper = objectMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /** 分页查询资源并脱敏敏感列。 */
    public PageResult<Map<String, Object>> list(AuthUser user, String resource, int page, int size) {
        ResourceSpec spec = spec(resource);
        permissions.require(user, spec.readPermission());
        PageRequest request = PageRequest.normalize(page, size, 500);
        List<Map<String, Object>> records = repository.snakeCase(repository.list(spec.table(), user.tenantId(),
                        request.page(), request.size())).stream().map(this::mask).toList();
        return PageResult.of(records, repository.count(spec.table(), user.tenantId()), request.page(), request.size());
    }

    /** 读取租户拥有的单条资源，不存在时返回统一 404。 */
    public Map<String, Object> get(AuthUser user, String resource, long id) {
        ResourceSpec spec = spec(resource);
        permissions.require(user, spec.readPermission());
        Map<String, Object> value = repository.get(spec.table(), spec.idColumn(), id, user.tenantId());
        if (value == null) {
            throw ApiException.notFound("Resource not found");
        }
        return mask(repository.snakeCase(value));
    }

    /** 清洗、插入并审计一条新资源。 */
    public Map<String, Object> create(AuthUser user, String resource, Map<String, Object> body, String key) {
        ResourceSpec spec = spec(resource);
        permissions.require(user, spec.writePermission());
        requireKey(key);
        return idempotency.execute(user.userId() + ":" + resource + ":create:" + key, () -> {
            Map<String, Object> value = repository.insert(spec.table(), spec.idColumn(), user.tenantId(),
                    sanitize(spec, body, true));
            audit.record(user, "RESOURCE_CREATE", resource, String.valueOf(value.get(camel(spec.idColumn()))),
                    Map.of("resource", resource));
            return mask(repository.snakeCase(value));
        });
    }

    /** 清洗、更新并审计已有资源，审计只保存字段名而不保存敏感值。 */
    public Map<String, Object> update(AuthUser user, String resource, long id, Map<String, Object> body, String key) {
        ResourceSpec spec = spec(resource);
        permissions.require(user, spec.writePermission());
        requireKey(key);
        return idempotency.execute(user.userId() + ":" + resource + ":update:" + id + ":" + key, () -> {
            Map<String, Object> value = repository.update(spec.table(), spec.idColumn(), id, user.tenantId(),
                    sanitize(spec, body, false));
            audit.record(user, "RESOURCE_UPDATE", resource, String.valueOf(id), Map.of("fields", body.keySet()));
            return mask(repository.snakeCase(value));
        });
    }

    /** 校验归属后软删除资源并记录审计。 */
    public void delete(AuthUser user, String resource, long id, String key) {
        ResourceSpec spec = spec(resource);
        permissions.require(user, spec.writePermission());
        requireKey(key);
        idempotency.execute(user.userId() + ":" + resource + ":delete:" + id + ":" + key, () -> {
            if (repository.get(spec.table(), spec.idColumn(), id, user.tenantId()) == null) {
                throw ApiException.notFound("Resource not found");
            }
            repository.softDelete(spec.table(), spec.idColumn(), id, user.tenantId());
            audit.record(user, "RESOURCE_DELETE", resource, String.valueOf(id), Map.of());
            return null;
        });
    }

    /** 从可信注册表解析资源；未知键在构造 SQL 前失败。 */
    private ResourceSpec spec(String resource) {
        ResourceSpec spec = specs.get(resource);
        if (spec == null) {
            throw ApiException.notFound("Unknown resource type");
        }
        return spec;
    }

    /** 所有通用写操作都必须携带幂等键。 */
    private void requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("Idempotency-Key header is required for write operations");
        }
    }

    /** 将不可信 JSON 转为安全 JDBC 参数，拒绝保留字段并保护凭据。 */
    private Map<String, Object> sanitize(ResourceSpec spec, Map<String, Object> source, boolean create) {
        Map<String, Object> result = new LinkedHashMap<>();
        String primaryKey = camel(spec.idColumn());
        String encodedSecret = ENCODED_SECRET_FIELDS.get(spec.table());
        source.forEach((key, value) -> {
            if (key == null || !SAFE_KEY.matcher(key).matches()) {
                throw ApiException.badRequest("Invalid resource field name");
            }
            String name = camel(key);
            if (RESERVED.contains(name)) {
                throw ApiException.badRequest("Reserved field cannot be written: " + key);
            }
            if (!create && name.equals(primaryKey)) {
                throw ApiException.badRequest("Resource ID cannot be changed");
            }
            if (result.containsKey(name)) {
                throw ApiException.badRequest("Duplicate resource field: " + key);
            }
            if (value == null) {
                return;
            }
            if (name.equals(encodedSecret) || SENSITIVE_FIELDS.contains(name)) {
                if (!(value instanceof String text)) {
                    throw ApiException.badRequest(key + " must be a string");
                }
                if (!create && (text.isBlank() || MASK.equals(text))) {
                    return;
                }
                if (name.equals(encodedSecret)) {
                    if (text.isBlank()) {
                        throw ApiException.badRequest(key + " is required");
                    }
                    result.put(name, passwordEncoder.encode(text));
                } else if (!text.isBlank()) {
                    result.put(name, text);
                }
                return;
            }
            if (isIdField(name)) {
                result.put(name, parseId(key, value));
                return;
            }
            if (value instanceof Map<?, ?> || value instanceof List<?>) {
                try {
                    result.put(name, objectMapper.writeValueAsString(value));
                } catch (Exception ex) {
                    throw ApiException.badRequest("Invalid JSON field: " + key);
                }
            } else if (value instanceof String text && TIME_FIELDS.contains(name) && !text.isBlank()) {
                try {
                    result.put(name, OffsetDateTime.parse(text).toLocalDateTime());
                } catch (Exception ex) {
                    try {
                        result.put(name, LocalDateTime.parse(text));
                    } catch (Exception ignored) {
                        result.put(name, text);
                    }
                }
            } else {
                result.put(name, value);
            }
        });
        return result;
    }

    /** 只接受非负精确整数 ID。 */
    private long parseId(String key, Object value) {
        try {
            if (value instanceof String text && !text.matches("\\d+")) {
                throw new NumberFormatException();
            }
            long id = new BigDecimal(value.toString()).longValueExact();
            if (id < 0) {
                throw new NumberFormatException();
            }
            return id;
        } catch (ArithmeticException | NumberFormatException ex) {
            throw ApiException.badRequest(key + " must be a valid numeric ID");
        }
    }

    /** 判断数字外键字段，同时排除不透明标识。 */
    private boolean isIdField(String name) {
        return name.equals("id") || name.endsWith("Id") && !NON_NUMERIC_IDS.contains(name);
    }

    /** 返回响应副本并遮蔽敏感数据库列。 */
    private Map<String, Object> mask(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(key, SENSITIVE_KEYS.contains(key) && value != null ? MASK : value));
        return result;
    }

    /** 将数据库列名转换为 camelCase。 */
    private String camel(String value) {
        String normalized = value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        return Arrays.stream(normalized.split("_"))
                .reduce((a, b) -> a + Character.toUpperCase(b.charAt(0)) + b.substring(1)).orElse(value);
    }
}
