package com.zhikeban.bishe.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Spring Security 骨架配置（ENG-007 任务①，可空实现）。
 *
 * <p>★ 本类同时是 <b>Spring Security 真实引用</b> 的落点（验收标准 {@code §ENG-007 A4a}：
 * 判的是"源码里真的用到 {@code org.springframework.security}"，不是只在 {@code pom} 挂依赖）。
 *
 * <p>★ 本单是骨架单：这里只给一条**占位**过滤链（放行探活端点 {@code /api/health}，
 * 其余一律要求认证）＋ 一个 BCrypt 口令编码器。**真正的 RBAC 与 JWT 过滤链属后续编码单**，
 * 不在本单范围内（概设 §3.4／详设的 {@code AuthService} 口径）。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** 口令编码器：概设 §4.4 的 {@code user.password} 明写 BCrypt 密文。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/health", "/actuator/health").permitAll()
                        .anyRequest().authenticated())
                .httpBasic(basic -> {
                });
        return http.build();
    }
}
