package com.railway.agent.common;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

/**
 * 面向 API 边界的本地时间解析工具。
 *
 * <p>把 Jackson 无法捕获的时间格式错误转换为统一 400，而不是泄漏为内部异常。
 * 业务时间仍使用数据库现有的 {@link LocalDateTime} 语义，避免隐式改变时区。</p>
 */
public final class DateTimeParser {
    /** 工具类不允许实例化。 */
    private DateTimeParser() {
    }

    /** 解析 ISO 本地时间，失败时给出安全且包含字段名的统一错误。 */
    public static LocalDateTime local(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest(field + " is required");
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest(field + " must be an ISO local date-time");
        }
    }
}
