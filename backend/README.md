# 后端（`backend/`）—— Spring Boot 3.5 · Java 21

课程问答平台的**全部业务与 RAG 链路**都在这里：认证、课程与成员、资料入库、混合检索、
问答生成与引用回填、错题本 / 复习 / 掌握度统计。

## 怎么起

```bash
# 仓库根：默认全栈（MySQL + 后端 + 前端）
docker compose up -d --build

# 只起后端（依赖 MySQL 已在跑）
docker compose up -d --build backend
curl -fsS http://localhost:8080/api/health     # {"status":"UP","db":"UP",...}
```

本地开发（需要本机 MySQL，或在 `application.yml` 里改数据源）：

```bash
cd backend
mvn test                       # 340 个测试 + JaCoCo 报告
mvn spring-boot:run            # 需要 MySQL；Flyway 会自动建表
```

## 模块

```
com.zhikeban.bishe
├── config/      Security（无状态 Bearer）、Clock、领域纯函数 Bean
├── controller/  REST 端点（auth / courses / materials / questions / review / statistics / wrong-book / rag）
├── service/     业务编排：课程权限、资料入库（切片+向量）、问答落库、错题与掌握度
├── rag/         HybridRetriever（向量+BM25→RRF）、PermissionFilter、PromptAssembler、
│                RagOrchestrator、CitationResolver、RagSmokeRunner
├── llm/         LlmClient 抽象、Ollama / OpenAI 实现、三级降级链
├── vector/      EmbeddingClient、VectorStore 双实现（Oracle / MySQL）与路由
├── security/    TokenService（带 TTL）、TokenAuthFilter、LoginUser
└── domain/ mapper/ web/   实体、MyBatis-Plus Mapper、统一异常出口与 DTO
```

## 配置（`application.yml`）

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `zhikeban.vector-store` | `mysql` | `mysql` = TB-28 全表扫描兜底；`oracle` = TB-27 原生向量 |
| `zhikeban.auth.token-ttl-minutes` | `720` | 令牌有效期（分钟） |
| `zhikeban.web.cors.allowed-origins` | `localhost:5173` 等 | CORS 白名单，逗号分隔 |
| `zhikeban.embedding.model` / `allow-fallback` | `bge-m3` / `false` | 默认不允许哈希兜底（失败要响亮） |
| `zhikeban.ingest.chunk-size` / `chunk-overlap` | `500` / `64` | 切片参数 |
| `zhikeban.ingest.max-chars` / `max-chunks` | `200000` / `400` | 单次入库上限 |
| `zhikeban.llm.ollama.*` | `127.0.0.1:11434`、`qwen2.5:7b,qwen2.5:3b` | 本地生成模型 |

## 测试

```bash
mvn test        # 340 tests（334 执行 + 6 个 Testcontainers 用例按环境跳过）
```

- 单元测试全部离线（Mockito + JDK 自带 `HttpServer` 桩），不连数据库、不打外网。
- 真库集成测试在 `src/test/java/.../integration/`，两种模式：
  - `MySqlContainerIntegrationTest`：Testcontainers 自动起 mysql:8.4（CI）；
  - `MySqlExternalIntegrationTest`：连现成库，
    `-Dit.mysql.url=... -Dit.mysql.user=... -Dit.mysql.password=...`。
- 覆盖 Flyway 建表、`MATCH ... AGAINST` ngram 全文、向量 upsert 与余弦、入库落库、健康检查。

## 边界

- 文档解析白名单：pdf / docx / pptx / txt / md / csv；扫描版 PDF 无文本层，需先 OCR（不做）。
- 令牌存在进程内，重启失效、多实例不共享；没有 Redis。
- MySQL 向量检索是应用层余弦 + 全表扫描（上限 5 万行），适合课程级小语料。
- Oracle 路径是可选增强，默认路径不依赖它。
