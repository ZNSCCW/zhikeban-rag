# 智课伴 · 校园课程问答平台

> 把课程资料变成可检索的知识库：**检索 → 生成 → 带出处的回答**。

老师建课、上传资料（PDF / DOCX / PPTX / 纯文本），系统切片、建索引；学生用邀请码加入后提问，
回答**只依据本课资料**，并给出可展开的引用卡片；答不出来就说"资料中未找到依据"。

后端 Spring Boot 3.5 + 前端 Vue 3，RAG 链路（混合检索、RRF、权限过滤、引用回填、三级降级）
全部自己实现，不套 LangChain。

---

## 能跑通什么

```
教师：注册/登录 → 建课（服务端生成邀请码）→ 建知识点 → 登记资料
      → 上传 PDF/DOCX/PPTX 或粘贴文本 → 解析 → 段落优先切片 → 嵌入 → 写向量
学生：注册/登录 → 邀请码加入课程 → 提问 → 回答 + 引用 + 链路留痕 → 会话历史
      → 错题本（关联知识点）→ 1/2/4/7/15/30 天复习 → 知识点掌握度统计
```

- **认证**：注册 / 登录 / 登出 / 当前用户，BCrypt 口令，Bearer 令牌（带 TTL，默认 12 小时）。
- **课程与成员**：教师建课、邀请码加入、成员判定（全系统唯一入口）、知识点维护。
- **文档入库**：`POST /api/materials/{id}/ingest-file` 上传 PDF / DOCX / PPTX / TXT / MD，
  抽取文本后按段落优先切片（默认 500 字、重叠 64），逐片取 `bge-m3` 向量，
  写 `material_chunk` + `chunk_embedding`；重新入库是**覆盖**而不是追加。
- **问答**：`POST /api/rag/ask` → 向量 + BM25 双路召回 → RRF → 权限过滤 → 提示词组装 →
  生成 → 引用回填；会话与消息落 `ai_chat` / `ai_message`。
- **错题与复习**：错题本（去重、知识点关联）、六节点复习计划、带时间衰减的掌握度、
  学生学习进度统计；重复提交返回 409，不重复计分。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 后端 | Java 21 · Spring Boot 3.5.4 · MyBatis-Plus 3.5.7 · Spring Security · Flyway |
| 数据库 | MySQL 8.4（27 张表，含向量兜底表；Flyway 建表） |
| 向量存储 | MySQL 兜底（默认，应用层余弦）· Oracle 23ai `VECTOR`（可选，Profile 切换） |
| 嵌入 | bge-m3（1024 维），Ollama 本地推理 |
| 大模型 | 可切换 `LlmClient`：Ollama 本地优先 → OpenAI 兼容 API → 全文检索兜底 |
| 文档解析 | PDFBox 3（PDF 文本层）· Apache POI 5（DOCX / PPTX） |
| 前端 | Vue 3.5 · Vite 6 · Pinia · Element Plus（按需引入）· ECharts（按需注册） |
| 部署 | Docker Compose（MySQL + 后端 + 前端，无 Redis） |

## RAG 主链路

```
导入：文件/文本 ─PDFBox/POI→ 文本 ─段落优先切片→ material_chunk ─bge-m3→ chunk_embedding
                                                          （1024 维，按 chunk_id 幂等覆盖）

提问：问题 ──┬─ 向量检索 Top8  ─┐
             └─ BM25 检索 Top8 ─┴─> RRF 融合(k=60) → Top5
                                        │
                                 权限过滤（课程成员；宁空不漏）
                                        │
                                 提示词组装（编号片段 + 长度预算）
                                        │
                                 生成（Ollama → API → 全文兜底）
                                        │
                                 引用回填（只认检索集合内的编号）
```

### 几个刻意的取舍

- **混合检索而非纯向量**：课程资料里专有名词、公式编号、代码符号多，BM25 对精确匹配更稳；
  两路各自独立降级（一路挂了用另一路）。
- **RRF 而非分数加权**：余弦相似度和 BM25 分数不同量纲，直接加权要么归一化、要么拍权重，
  不可解释；RRF 只看排名。
- **权限过滤放在提示词之前**：越权片段一律丢弃，过滤异常时也是全部丢弃；入口另有一层
  `requireMember`，两层不能互相替代。
- **引用编号白名单**：模型写了越界编号（`[99]`）直接丢弃；模型一个编号都没写时，
  服务端回填前 3 片并标 `modelCited=false`，前端显示"依据片段（模型未标注）"——
  不把"检索到了"伪装成"模型引用了"。
- **降级不算失败**：供方不可用时走全文兜底，`degraded=true` 与原因如实带回，不静默。
- **嵌入失败响亮失败**：默认不允许哈希兜底，Ollama 不可用时入库直接 503，
  不会悄悄退化成"看起来能搜、其实是字符哈希"。

## 快速开始

前置：Docker（含 Compose）、本机 [Ollama](https://ollama.com)
（`ollama pull bge-m3 && ollama pull qwen2.5:7b`）。

```bash
cp .env.example .env
docker compose up -d --build
curl -fsS http://localhost:8080/api/health
# {"status":"UP","db":"UP","service":"zhikeban-backend","authenticated":false}
```

前端：<http://localhost:5173>　后端：<http://localhost:8080>

> 容器内访问本机 Ollama 走 `host.docker.internal`，compose 已默认注入。
> 没有 Ollama 时可以只验证链路：启动后端时加 `EMBEDDING_ALLOW_FALLBACK=true`，
> 嵌入会退化为确定性的哈希向量（非语义），生成走全文兜底——功能通、效果不能代表真实水平。

### 一键端到端冒烟

```bash
BASE=http://localhost:8080/api bash tools/e2e/smoke.sh
```

覆盖 14 项检查：注册/登录 → 建课 → 知识点 → 资料入库（切片数、维度回显）→ 提问（引用、降级）
→ 非成员 403 / 加入后 200 → 错题本 → 复习语义 → 掌握度统计 → 会话历史。
用户名带时间戳后缀，可反复运行。

## 主要 API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/register` · `/login` · `/logout` | 认证 |
| GET | `/api/auth/me` | 当前用户 |
| POST | `/api/courses` | 建课（教师 = 登录用户，邀请码服务端生成） |
| POST | `/api/courses/join` | 邀请码加入 |
| PUT/PATCH/DELETE | `/api/courses/{id}` | 改删（仅授课教师） |
| GET/POST | `/api/courses/{id}/knowledge-points` | 知识点列表（成员）/ 新建（教师） |
| GET/POST | `/api/materials?courseId=` | 资料列表（含 `chunkCount`）/ 登记 |
| POST | `/api/materials/{id}/ingest` | 纯文本 → 切片 → 嵌入 → 向量 |
| POST | `/api/materials/{id}/ingest-file` | 文件（PDF/DOCX/PPTX/TXT/MD）→ 同上 |
| GET | `/api/materials/{id}/chunks` | 切片预览 |
| POST | `/api/rag/ask` | 提问（回答 + 引用 + 降级 + 阶段留痕） |
| GET | `/api/rag/chats?courseId=` · `/chats/{id}` | 我的会话 / 会话详情 |
| GET/POST | `/api/questions` | 问答社区（发帖 / 回复 / 采纳） |
| GET/POST/PUT/DELETE | `/api/wrong-book` | 错题本 |
| GET | `/api/review/today` · POST `/{id}/complete` · `/{id}/skip` | 复习 |
| GET | `/api/statistics/knowledge?courseId=` | 知识点掌握度 |

错误体统一为 `{status, error, message}`；`401` = 未登录/令牌过期，`403` = 非成员或非教师，
`409` = 重复提交。

## 目录结构

```
backend/                 Spring Boot 后端
  src/main/java/com/zhikeban/bishe/
    rag/                 HybridRetriever、RagOrchestrator、PermissionFilter、CitationResolver
    llm/                 LlmClient、Ollama/OpenAI、三级降级链
    vector/              VectorStore 双实现、EmbeddingClient
    service/             课程权限、文档解析、入库、问答落库、错题与掌握度
    controller/          REST 端点
  src/main/resources/db/migration/{mysql,oracle}/   Flyway 迁移
  src/test/java/.../integration/                    真库集成测试（两种模式）
frontend/                Vue 3 前端（8 个页面）
tools/e2e/smoke.sh       端到端冒烟脚本
tools/experiment/        RAG 对照实验
docker-compose.yml       全栈编排
schema.sql               人读 DDL（与 Flyway 迁移的表名集合一致）
```

## 测试

```bash
cd backend && mvn test
```

- **340 个测试**，行覆盖 **89.8%**、分支 **76.5%**（JaCoCo：
  `backend/target/site/jacoco/index.html`）。
- 单元测试全部离线（Mockito + JDK 自带 `HttpServer` 桩），不连库、不打外网。
- **真库集成测试**（6 个用例）：Flyway 7 份迁移在 MySQL 8.4 建出 27 张表、
  `FULLTEXT ... WITH PARSER ngram` 中文召回、`chunk_embedding` upsert 与余弦排序、
  入库链路落库、健康检查。两种跑法：
  - `MySqlContainerIntegrationTest`：Testcontainers 自动起 mysql:8.4（CI 用）；
  - `MySqlExternalIntegrationTest`：连现成 MySQL，`-Dit.mysql.url=...` 启用。
- 前端：`TEMP=./.tmp npx vite build`（Windows 本机 esbuild 需要把 TEMP 指到工作区内）。

## 验证状态（哪些是真的跑过）

| 项 | 状态 |
| --- | --- |
| 后端 340 个测试 | ✅ `mvn test` 通过 |
| 真库集成测试 6 项 | ✅ 外部 MySQL 模式实跑通过（MySQL 8.4.11） |
| 端到端 HTTP 冒烟 14 项 | ✅ 真实 MySQL + 真实 HTTP 通过 |
| 文件上传入库（multipart） | ✅ TXT/MD 实跑；PDF/DOCX/PPTX 由单测生成真文件验证 |
| 全栈 `docker compose up` | ⚠️ 未复测（验证环境只有 Docker CLI，未跑 compose 全栈） |
| Testcontainers 自动起库 | ⚠️ 代码已就绪；本机 Docker Desktop 的 npipe 客户端连不上，故用外部库模式验证 |
| Oracle 向量路径 | ⚠️ 未复测（默认路径只验证 MySQL 兜底实现） |
| 压测 / 并发吞吐 | ❌ 未做，不提供 QPS 数字 |
| 真实 176 页课件解析 | ❌ 未验证（只用程序生成的小文件验证解析正确性） |

## 小样本对照实验

`tools/experiment/` 下有 6 道题、同一模型（qwen2.5:7b）的"带检索 vs 裸模型"对照：
带检索 5/6，裸模型 1/6。

> ⚠️ 这是**方法验证，不是效果评估**：6 道题、单一模型、关键词判分。
> 它只能说明"课程特定事实需要检索"，**不能**推出"系统准确率 83%"。
> 数字来自作者 2026-10-30 的运行记录（`tools/experiment/results/`），本轮未复测；
> 语料涉及教材版权，不在仓库内。

## 已知边界

- **扫描版 PDF 抽不出文本**：PDFBox 只读文本层，扫描件需要先 OCR（本仓库不做 OCR）。
- **不支持旧版 `.doc` / `.ppt`**：白名单是 pdf / docx / pptx / txt / md / csv。
- **令牌是进程内记忆表**：有 TTL、重启失效、多实例不共享，没有 Redis。
- **MySQL 向量检索是应用层余弦 + 全表扫描**：单次上限 5 万行，适合课程级语料。
- **切片是启发式**：段落优先 + 定长窗口兜底，不是语义分句，长段落跨节时仍可能切断。

## License

MIT
