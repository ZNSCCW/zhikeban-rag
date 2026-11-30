package com.zhikeban.bishe.integration;

import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 用 **Testcontainers 起 mysql:8.4** 跑真库集成测试（CI 与"有 Docker 且 npipe 可用"的机器）。
 *
 * <p>★ 没有 Docker 时整类跳过（{@code disabledWithoutDocker = true}）。
 * 本机如果 Testcontainers 连不上 Docker（某些 Windows + Docker Desktop 组合的 npipe 问题），
 * 用 {@link MySqlExternalIntegrationTest} + {@code -Dit.mysql.url=...} 跑同一批用例。
 */
@Testcontainers(disabledWithoutDocker = true)
@Import(AbstractMySqlIntegrationTest.StubEmbeddingConfig.class)
class MySqlContainerIntegrationTest extends AbstractMySqlIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("zhikeban")
            .withUsername("zhikeban")
            .withPassword("zhikeban")
            .withCommand("--character-set-server=utf8mb4",
                    "--collation-server=utf8mb4_0900_ai_ci",
                    "--default-time-zone=+08:00");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true");
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
    }
}
