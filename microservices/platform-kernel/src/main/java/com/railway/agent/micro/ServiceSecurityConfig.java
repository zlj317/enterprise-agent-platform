package com.railway.agent.micro;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;

/** 领域服务统一使用无状态 Security 链，公开路径由各服务配置显式声明。 */
@Configuration
@EnableWebSecurity
public class ServiceSecurityConfig {
    @Bean
    public InternalIdentityFilter internalIdentityFilter(InternalHmac hmac, ObjectMapper objectMapper,
            @Value("${app.security.public-paths:}") String publicPaths) {
        List<String> paths = Arrays.stream(publicPaths.split(",")).map(String::trim).filter(path -> !path.isEmpty()).toList();
        return new InternalIdentityFilter(hmac, objectMapper, paths);
    }

    @Bean
    public SecurityFilterChain serviceSecurityFilterChain(HttpSecurity http, InternalIdentityFilter identityFilter,
            CorsConfigurationSource corsSource, @Value("${app.security.public-paths:}") String publicPaths) throws Exception {
        List<String> paths = Arrays.stream(publicPaths.split(",")).map(String::trim).filter(path -> !path.isEmpty()).toList();
        http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsSource))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(identityFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(authorize -> {
                    // 指标端点供内网 Prometheus 抓取；部署时仍应限制其网络暴露范围。
                    authorize.requestMatchers("/actuator/health/**", "/actuator/prometheus", "/error").permitAll();
                    paths.forEach(path -> authorize.requestMatchers(path).permitAll());
                    authorize.anyRequest().authenticated();
                });
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}") String allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(",")).map(String::trim).filter(value -> !value.isEmpty()).toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("Content-Disposition"));
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
