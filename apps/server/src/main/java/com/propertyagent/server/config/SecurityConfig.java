package com.propertyagent.server.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 安全配置骨架（System Design §6.1）。
 *
 * <p>骨架阶段只放行健康检查与内部服务占位端点，其余请求一律需要认证；
 * 状态修改接口启用 CSRF；密码哈希采用 Argon2id（BouncyCastle 实现）。</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String[] ANONYMOUS_WHITELIST = {
            "/actuator/health",
            "/internal/healthz"
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers(ANONYMOUS_WHITELIST))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(ANONYMOUS_WHITELIST).permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable());
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }
}
