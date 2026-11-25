package com.railway.agent.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/** 两套部署共用的 Jackson 3 配置，避免 JavaScript 解析大整数 ID 时丢失精度。 */
@Configuration
public class JacksonConfig implements JsonMapperBuilderCustomizer {
    /** JavaScript 可以精确表示的最大安全整数。 */
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    /** 为包装类型和基本类型注册相同的安全序列化器。 */
    @Override
    public void customize(JsonMapper.Builder builder) {
        SimpleModule module = new SimpleModule();
        module.addSerializer(Long.class, new SafeLongSerializer(Long.class));
        module.addSerializer(long.class, new SafeLongSerializer(long.class));
        builder.addModule(module);
    }

    /** 安全范围内输出 JSON 数字，Snowflake ID 输出精确十进制字符串。 */
    private static final class SafeLongSerializer extends StdSerializer<Long> {
        /** 向序列化器基类声明实际处理的 Java 类型。 */
        private SafeLongSerializer(Class<?> type) {
            super(type);
        }

        @Override
        public void serialize(Long value, JsonGenerator generator, SerializationContext context) {
            if (value < -MAX_SAFE_INTEGER || value > MAX_SAFE_INTEGER) {
                generator.writeString(value.toString());
            } else {
                generator.writeNumber(value.longValue());
            }
        }
    }
}
