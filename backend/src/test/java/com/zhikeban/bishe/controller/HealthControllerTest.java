package com.zhikeban.bishe.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * `HealthController` 单测——探活必须**真的探数据库**，不是无条件返回 UP
 * （compose 拿它当 readiness，永远 UP 等于永远不健康）。
 */
class HealthControllerTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static DataSource dataSource(boolean valid) throws SQLException {
        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        when(ds.getConnection()).thenReturn(conn);
        when(conn.isValid(1)).thenReturn(valid);
        return ds;
    }

    @Test
    void reportsUpAndUnauthenticatedWhenTheDatabaseIsReachable() throws Exception {
        HealthController controller = new HealthController(dataSource(true));

        ResponseEntity<Map<String, Object>> resp = controller.health();

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).containsEntry("status", "UP")
                .containsEntry("db", "UP")
                .containsEntry("service", "zhikeban-backend")
                .containsEntry("authenticated", false);
    }

    @Test
    void reports503AndDownWhenTheDatabaseIsUnreachable() throws Exception {
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenThrow(new SQLException("connection refused"));

        ResponseEntity<Map<String, Object>> resp = new HealthController(ds).health();

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(resp.getBody()).containsEntry("status", "DOWN").containsEntry("db", "DOWN");
    }

    @Test
    void reports503WhenTheConnectionIsNotValid() throws Exception {
        ResponseEntity<Map<String, Object>> resp = new HealthController(dataSource(false)).health();

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(resp.getBody()).containsEntry("status", "DOWN");
    }

    @Test
    void reportsAuthenticatedWhenTheTokenFilterPopulatedTheContext() throws Exception {
        HealthController controller = new HealthController(dataSource(true));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("principal", null, java.util.List.of()));

        assertThat(controller.health().getBody()).containsEntry("authenticated", true);
    }

    @Test
    void anUnverifiedTokenCountsAsNotAuthenticated() throws Exception {
        HealthController controller = new HealthController(dataSource(true));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("principal", "credentials"));

        assertThat(controller.health().getBody()).containsEntry("authenticated", false);
    }

    /** ★ 真实启动验证时踩到过：匿名令牌的 isAuthenticated() 也是 true，必须显式排除。 */
    @Test
    void anonymousAuthenticationIsNotReportedAsLoggedIn() throws Exception {
        HealthController controller = new HealthController(dataSource(true));
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.AnonymousAuthenticationToken(
                        "anonymous-key", "anonymousUser",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_ANONYMOUS"))));

        assertThat(controller.health().getBody()).containsEntry("authenticated", false);
    }
}
