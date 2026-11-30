package com.zhikeban.bishe.config;

import com.zhikeban.bishe.security.TokenAuthFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Spring Security 配置：**无状态 + Bearer 令牌**。
 *
 * <p>★ 放行清单只有健康检查、注册、登录、CORS 预检；其余一律要求认证。
 *
 * <p>★★ 本轮修复的 CORS：原先是 {@code allowedOriginPatterns("*")} + {@code allowCredentials(true)}
 * ——任意站点都能带着用户凭证发跨域请求。令牌走 {@code Authorization} 头、
 * 前端不依赖 Cookie ⇒ {@code allowCredentials} 必须为 {@code false}，
 * 允许来源改为**可配置白名单**（默认只放行本地 dev server）。
 *
 * <p>★ 真正的 RBAC（{@code user_role} / {@code role}）仍属后续工作：当前授权模型是
 * "登录用户 + 课程成员/教师"两级，见 {@code CourseService}。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** 口令编码器：BCrypt 密文入库。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, TokenAuthFilter tokenAuthFilter,
                                                   CorsConfigurationSource corsConfigurationSource)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // ★ 未认证必须回 401（前端只对 401 清令牌）；默认链路对匿名请求给的是 403，
                //   会让"令牌过期"看起来像"没有权限"，用户退不出去
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) ->
                                writeError(response, 401, "Unauthorized", "未认证：请先登录或登录已过期"))
                        .accessDeniedHandler((request, response, e) ->
                                writeError(response, 403, "Forbidden", "无权访问该资源")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/health", "/actuator/health", "/error").permitAll()
                        .requestMatchers("/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(tokenAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** 在过滤器层直接写统一错误体（控制器层的 {@code ApiExceptionHandler} 此时还没进场）。 */
    private static void writeError(jakarta.servlet.http.HttpServletResponse response, int status,
                                   String error, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"error\":\"" + error
                + "\",\"message\":\"" + message + "\"}");
    }

    /**
     * CORS：只放行配置里列出的来源（逗号分隔），且**不允许携带凭证**
     * ——令牌由前端显式放在 {@code Authorization} 头里，不依赖 Cookie。
     *
     * @param allowedOrigins 逗号分隔的来源白名单；为空时用本地开发默认值
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${zhikeban.web.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}") String allowedOrigins) {
        String originSpec = allowedOrigins == null || allowedOrigins.isBlank()
                ? "http://localhost:5173,http://127.0.0.1:5173" : allowedOrigins;
        List<String> origins = Arrays.stream(originSpec.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();

        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept"));
        cfg.setAllowCredentials(false);
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
