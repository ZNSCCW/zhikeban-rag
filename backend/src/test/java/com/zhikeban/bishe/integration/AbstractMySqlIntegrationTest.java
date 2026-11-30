package com.zhikeban.bishe.integration;

import com.zhikeban.bishe.controller.HealthController;
import com.zhikeban.bishe.domain.entity.MaterialChunk;
import com.zhikeban.bishe.mapper.MaterialChunkMapper;
import com.zhikeban.bishe.service.IngestService;
import com.zhikeban.bishe.vector.EmbeddingClient;
import com.zhikeban.bishe.vector.SearchHit;
import com.zhikeban.bishe.vector.SearchQuery;
import com.zhikeban.bishe.vector.VectorRecord;
import com.zhikeban.bishe.vector.VectorStore;
import com.zhikeban.bishe.web.dto.IngestDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * **真 MySQL 集成测试的公共用例**——补的正是此前"一条 SQL 都没被真跑过"的缺口：
 * Flyway 建表、`FULLTEXT ... WITH PARSER ngram`、`chunk_embedding` 的 upsert 与余弦检索、
 * 入库链路落库、健康检查。
 *
 * <p>★★ 两种跑法，用例完全一致：
 * <ul>
 *   <li>{@link MySqlContainerIntegrationTest}：Testcontainers 起 mysql:8.4（CI / 有 Docker 时）；</li>
 *   <li>{@link MySqlExternalIntegrationTest}：连一个现成的 MySQL（本机 Docker CLI 起的容器、
 *       或远程库），通过 {@code -Dit.mysql.url=...} 启用。</li>
 * </ul>
 * 没有 Docker 且没给外部库时，两种都跳过——**不把"没跑"伪装成"通过"**。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("vector-mysql")
abstract class AbstractMySqlIntegrationTest {

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected MaterialChunkMapper chunkMapper;
    @Autowired
    protected VectorStore vectorStore;
    @Autowired
    protected IngestService ingestService;
    @Autowired
    protected HealthController healthController;

    /* ── 数据隔离：每个用例前清空业务表（按外键顺序反着来） ─────────────── */

    @BeforeEach
    void cleanDatabase() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS=0");
        for (String table : List.of("chunk_embedding", "material_chunk", "material",
                "course_member", "knowledge_point", "wrong_kp", "review_task", "wrong_book",
                "ai_feedback", "ai_message", "ai_chat", "course", "user")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.execute("SET FOREIGN_KEY_CHECKS=1");
    }

    protected long insertUser(String username) {
        jdbc.update("INSERT INTO `user` (username, password, nickname, status, deleted) "
                + "VALUES (?, '$2a$hash', ?, 1, 0)", username, username);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    protected long insertCourse(long teacherId, String inviteCode) {
        jdbc.update("INSERT INTO course (name, teacher_id, semester, invite_code, status, deleted) "
                + "VALUES ('数据库原理', ?, '2026-2027-1', ?, 1, 0)", teacherId, inviteCode);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    protected long insertMaterial(long courseId, long uploaderId) {
        jdbc.update("INSERT INTO material (course_id, name, type, size, storage_path, uploader_id, "
                + "parse_status, download_count, deleted) "
                + "VALUES (?, '第1章.txt', 'TEXT', 0, 'local://x', ?, 0, 0, 0)", courseId, uploaderId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    protected long insertChunk(long materialId, String content) {
        jdbc.update("INSERT INTO material_chunk (material_id, chunk_index, content, chapter, deleted) "
                + "VALUES (?, 0, ?, '第1章', 0)", materialId, content);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /* ── 用例 ─────────────────────────────────────────────────────────── */

    @Test
    void flywayCreatesEveryTable() {
        Integer tables = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'",
                Integer.class);

        assertThat(tables).isEqualTo(27);
        for (String required : List.of("user", "course", "material", "material_chunk",
                "chunk_embedding", "knowledge_point", "ai_chat", "ai_message", "review_task", "wrong_book")) {
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
                    Integer.class, required)).as("表 %s 应存在", required).isEqualTo(1);
        }
    }

    @Test
    void fullTextSearchHitsChineseWithNgramParser() {
        long userId = insertUser("student-ft");
        long courseId = insertCourse(userId, "ABCD2345");
        long materialId = insertMaterial(courseId, userId);
        insertChunk(materialId, "余弦相似度等于两个向量的点积除以模长乘积，取值范围是负一到一。");

        List<MaterialChunk> hits = chunkMapper.searchFullText(courseId, "余弦相似度", 5);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getContent()).contains("余弦相似度");

        assertThat(chunkMapper.searchFullText(courseId, "量子力学纠缠", 5)).isEmpty();
    }

    @Test
    void fullTextSearchIsScopedToTheCourse() {
        long userId = insertUser("student-scope");
        long courseA = insertCourse(userId, "AAAA1111");
        long courseB = insertCourse(userId, "BBBB2222");
        insertChunk(insertMaterial(courseA, userId), "事务隔离级别有四种。");
        insertChunk(insertMaterial(courseB, userId), "事务隔离级别有四种。");

        assertThat(chunkMapper.searchFullText(courseA, "事务隔离级别", 5)).hasSize(1);
        assertThat(chunkMapper.searchFullText(courseB, "事务隔离级别", 5)).hasSize(1);
    }

    @Test
    void vectorUpsertAndCosineSearchRankBySimilarity() {
        long userId = insertUser("student-vec");
        long courseId = insertCourse(userId, "CCCC3333");
        long materialId = insertMaterial(courseId, userId);
        long near = insertChunk(materialId, "很近的那一片");
        long far = insertChunk(materialId, "很远的那一片");

        vectorStore.upsert(List.of(
                new VectorRecord(near, courseId, 3, new float[]{1f, 0f, 0f},
                        "{\"materialName\":\"第1章.txt\",\"chapter\":\"第1章\",\"pageNo\":1}"),
                new VectorRecord(far, courseId, 3, new float[]{0f, 1f, 0f},
                        "{\"materialName\":\"第1章.txt\",\"chapter\":\"第1章\",\"pageNo\":2}")));

        List<SearchHit> hits = vectorStore.search(
                new SearchQuery(null, new float[]{1f, 0.1f, 0f}, List.of(courseId), 5));

        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).chunkId()).isEqualTo(near);
        assertThat(hits.get(0).score()).isGreaterThan(0.9d);
        assertThat(hits.get(0).content()).isEqualTo("很近的那一片");

        // 幂等：同 chunk_id 再写一次是更新，不是追加
        vectorStore.upsert(List.of(new VectorRecord(near, courseId, 3, new float[]{0f, 0f, 1f}, "{}")));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM chunk_embedding WHERE chunk_id = ?", Integer.class, near)).isEqualTo(1);
    }

    @Test
    void ingestServiceWritesChunksVectorsAndUpdatesParseStatus() {
        long userId = insertUser("teacher-ingest");
        long courseId = insertCourse(userId, "DDDD4444");
        long materialId = insertMaterial(courseId, userId);

        String text = "第一段讲事务的 ACID。\n\n第二段讲隔离级别与幻读。";
        IngestDtos.IngestResult result = ingestService.ingest(materialId, userId,
                new IngestDtos.IngestRequest(text, "第2章"));

        assertThat(result.chunks()).isGreaterThanOrEqualTo(1);
        assertThat(result.dim()).isEqualTo(8);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM material_chunk WHERE material_id = ?",
                Integer.class, materialId)).isEqualTo(result.chunks());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chunk_embedding WHERE course_id = ?",
                Integer.class, courseId)).isEqualTo(result.chunks());
        assertThat(jdbc.queryForObject("SELECT parse_status FROM material WHERE id = ?",
                Integer.class, materialId)).isEqualTo(1);

        // 入库后 BM25 一路立刻可召回
        assertThat(chunkMapper.searchFullText(courseId, "隔离级别", 5)).isNotEmpty();

        // 重新入库是覆盖而不是追加
        ingestService.ingest(materialId, userId, new IngestDtos.IngestRequest("只有一段新内容", null));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM material_chunk WHERE material_id = ?",
                Integer.class, materialId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chunk_embedding WHERE course_id = ?",
                Integer.class, courseId)).isEqualTo(1);
    }

    @Test
    void healthCheckIsUpAgainstARealDatabase() {
        assertThat(healthController.health().getStatusCode().value()).isEqualTo(200);
        assertThat(healthController.health().getBody()).containsEntry("db", "UP");
    }

    /** 测试用确定性嵌入：8 维、按文本哈希生成并归一化，不依赖 Ollama。 */
    @org.springframework.context.annotation.Configuration
    static class StubEmbeddingConfig {

        @Bean
        @Primary
        EmbeddingClient stubEmbeddingClient() {
            return new EmbeddingClient() {
                @Override
                public float[] embed(String text) {
                    float[] v = new float[8];
                    int h = text == null ? 0 : text.hashCode();
                    double norm = 0;
                    for (int i = 0; i < v.length; i++) {
                        v[i] = ((h >> (i * 3)) & 0xF) + 1f;
                        norm += (double) v[i] * v[i];
                    }
                    double len = Math.sqrt(norm);
                    for (int i = 0; i < v.length; i++) {
                        v[i] = (float) (v[i] / len);
                    }
                    return v;
                }

                @Override
                public int dim() {
                    return 8;
                }

                @Override
                public String provider() {
                    return "stub";
                }
            };
        }
    }
}
