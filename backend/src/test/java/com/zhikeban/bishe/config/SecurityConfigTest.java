package com.zhikeban.bishe.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * `SecurityConfig` 单测——口令编码器（BCrypt）与 **CORS 白名单**。
 *
 * <p>★ 回归点：旧配置是 {@code allowedOriginPatterns("*")} + {@code allowCredentials(true)}，
 * 等于任意站点都能带凭证跨域。现在必须"只放行白名单 + 不允许凭证"。
 */
class SecurityConfigTest {

    private final SecurityConfig config = new SecurityConfig();

    @Test
    void passwordEncoderIsBcryptAndVerifiesRoundTrip() {
        PasswordEncoder encoder = config.passwordEncoder();

        String hash = encoder.encode("secret-123");
        assertThat(hash).startsWith("$2").isNotEqualTo("secret-123");
        assertThat(encoder.matches("secret-123", hash)).isTrue();
        assertThat(encoder.matches("wrong", hash)).isFalse();
    }

    @Test
    void corsOnlyAllowsTheConfiguredOriginsAndNeverSendsCredentials() {
        CorsConfigurationSource source =
                config.corsConfigurationSource("http://localhost:5173, https://demo.example.com");

        CorsConfiguration cfg = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/courses"));

        assertThat(cfg).isNotNull();
        assertThat(cfg.getAllowedOrigins()).containsExactly("http://localhost:5173", "https://demo.example.com");
        assertThat(cfg.getAllowedOriginPatterns()).isNull();
        assertThat(cfg.getAllowedMethods()).contains("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
        assertThat(cfg.getAllowedHeaders()).contains("Authorization", "Content-Type");
        assertThat(cfg.getAllowCredentials()).isFalse();
    }

    @Test
    void blankOriginPropertyFallsBackToTheLocalDevServer() {
        CorsConfiguration cfg = config.corsConfigurationSource("  ")
                .getCorsConfiguration(new MockHttpServletRequest("GET", "/api/health"));

        assertThat(cfg).isNotNull();
        assertThat(cfg.getAllowedOrigins()).containsExactly("http://localhost:5173", "http://127.0.0.1:5173");
        assertThat(cfg.getAllowCredentials()).isFalse();
    }
}
