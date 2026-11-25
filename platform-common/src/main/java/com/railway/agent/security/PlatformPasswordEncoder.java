package com.railway.agent.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 两套部署共用的 Spring Security 密码编码器。
 *
 * <p>新密码使用带 {@code {bcrypt}} 前缀的自描述格式；无前缀 BCrypt 与演示 {@code {noop}}
 * 仅用于兼容已有数据，生产初始化数据不得继续使用明文兼容格式。</p>
 */
@Component
public class PlatformPasswordEncoder implements PasswordEncoder {
    /** BCrypt 每次编码生成新盐，避免相同密码产生相同哈希。 */
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

    /** 对明文密码执行 BCrypt，并写入算法标识。 */
    @Override
    public String encode(CharSequence rawPassword) {
        return "{bcrypt}" + bcrypt.encode(rawPassword);
    }

    /** 根据存储格式校验密码；空值安全返回失败。 */
    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        if (encodedPassword == null) {
            return false;
        }
        if (encodedPassword.startsWith("{noop}")) {
            // 仅允许旧演示账号迁移；使用常量时间比较降低时序差异。
            return MessageDigest.isEqual(encodedPassword.substring(6).getBytes(StandardCharsets.UTF_8),
                    rawPassword.toString().getBytes(StandardCharsets.UTF_8));
        }
        String value = encodedPassword.startsWith("{bcrypt}") ? encodedPassword.substring(8) : encodedPassword;
        return bcrypt.matches(rawPassword, value);
    }
}
