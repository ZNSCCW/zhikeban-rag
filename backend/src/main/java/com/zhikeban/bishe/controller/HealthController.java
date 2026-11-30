package com.zhikeban.bishe.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 探活端点（`GET /api/health`）。
 *
 * <p>★★ 本轮修复：原实现**无条件**返回 {@code status=UP}，哪怕数据库已经断了——
 * 而 docker-compose 把它当 readiness 用，等于永远健康。现在探一次数据库连接：
 * 连不上返回 **503 + DOWN**（{@code curl -fsS} 会失败 ⇒ 容器被判不健康，这是想要的语义）。
 *
 * <p>★ 只探**数据库**：不探 Ollama/OpenAI。生成侧不可用是**可降级**的（全文兜底），
 * 不该让整个实例被判死；它的健康度体现在回答的 {@code degraded} 字段上。
 */
@RestController
@RequestMapping("/api")
public class HealthController {

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp = databaseUp();
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dbUp ? "UP" : "DOWN");
        body.put("db", dbUp ? "UP" : "DOWN");
        body.put("service", "zhikeban-backend");
        // ★ 匿名访问在过滤器链里会被放一个 AnonymousAuthenticationToken，它的 isAuthenticated() 也是 true
        //   ⇒ 必须显式排除，否则"未登录"会被报成"已登录"（真实启动验证时踩到过）
        body.put("authenticated", isAuthenticated(auth));
        return ResponseEntity.status(dbUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    private static boolean isAuthenticated(Authentication auth) {
        return auth != null
                && auth.isAuthenticated()
                && !(auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
    }

    private boolean databaseUp() {
        try (Connection conn = dataSource.getConnection()) {
            return conn.isValid(1);
        } catch (Exception e) {
            return false;
        }
    }
}
