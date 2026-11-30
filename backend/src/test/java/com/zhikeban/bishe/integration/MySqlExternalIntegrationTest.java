package com.zhikeban.bishe.integration;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 连**一个现成的 MySQL** 跑同一批真库用例——不依赖 Testcontainers 的 Docker 客户端。
 *
 * <p>★ 启用条件：{@code -Dit.mysql.url=...}。典型用法（本机 Docker CLI 起的容器）：
 *
 * <pre>
 * docker run -d --name zhikeban-it -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=zhikeban \
 *   -p 13306:3306 mysql:8.4
 * mvn test -Dtest=MySqlExternalIntegrationTest \
 *   -Dit.mysql.url="jdbc:mysql://127.0.0.1:13306/zhikeban?useSSL=false&allowPublicKeyRetrieval=true" \
 *   -Dit.mysql.user=root -Dit.mysql.password=root
 * </pre>
 *
 * <p>★ 没给参数时整类不执行（JUnit 的 {@code @EnabledIfSystemProperty}），
 * 所以普通 {@code mvn test} 不会因为"没有库"而报错。
 */
@EnabledIfSystemProperty(named = "it.mysql.url", matches = ".+")
@Import(AbstractMySqlIntegrationTest.StubEmbeddingConfig.class)
class MySqlExternalIntegrationTest extends AbstractMySqlIntegrationTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("it.mysql.url"));
        registry.add("spring.datasource.username", () -> System.getProperty("it.mysql.user", "root"));
        registry.add("spring.datasource.password", () -> System.getProperty("it.mysql.password", "root"));
        registry.add("spring.flyway.enabled", () -> true);
    }
}
