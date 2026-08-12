package com.propertyagent.server.config;

import com.propertyagent.server.shared.HmacServiceAuthFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 安全配置骨架（System Design §6.1）。
 *
 * <p>骨架阶段只放行健康检查；{@code /internal/*} 由 {@link HmacServiceAuthFilter}
 * 完成服务身份认证（ADR-013），不进入匿名白名单语义；状态修改接口启用 CSRF；
 * 密码哈希采用 Argon2id（BouncyCastle 实现）。</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String[] ANONYMOUS_WHITELIST = {
            "/actuator/health",
            "/internal/healthz"
    };

    private static final String[] CSRF_IGNORE = {
            "/actuator/health",
            "/internal/healthz"
    };

    private final HmacServiceAuthFilter hmacServiceAuthFilter;

    public SecurityConfig(HmacServiceAuthFilter hmacServiceAuthFilter) {
        this.hmacServiceAuthFilter = hmacServiceAuthFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers(CSRF_IGNORE))
                .addFilterBefore(hmacServiceAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        // /internal/healthz 的 permitAll 仅是授权层放行：
                        // 真正的认证门禁由 HmacServiceAuthFilter 在授权前强制执行。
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
