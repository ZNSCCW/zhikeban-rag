# 智课伴 · 校园课程 RAG 问答平台

[![CI](https://github.com/ZNSCCW/zhikeban-rag/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ZNSCCW/zhikeban-rag/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.4-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![MySQL](https://img.shields.io/badge/MySQL-8.4-4479A1?logo=mysql&logoColor=white)](https://www.mysql.com/)
[![Vue](https://img.shields.io/badge/Vue-3.5-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

> 把课程资料变成可检索的知识库：文档上传 → 解析 → 切片 → 嵌入 → 混合检索 → 生成 → 带出处的回答。
> 回答只依据本课资料，引用可展开；检索不到依据就明说，不编。
>
> 后端 Spring Boot 3.5 + 前端 Vue 3，RAG 链路自己实现（不套 LangChain），附真库集成测试、端到端冒烟与踩坑记录。

---

## 目录

- [架构图](#架构图)
- [技术栈](#技术栈)
- [模块说明](#模块说明)
- [快速启动](#快速启动)
- [接口概览](#接口概览)
- [项目亮点](#项目亮点)
- [实测验证](#实测验证)
- [踩坑与修复记录](#踩坑与修复记录)
- [性能观察](#性能观察)
- [局限与未覆盖](#局限与未覆盖)
- [项目结构](#项目结构)

---

## 架构图

```mermaid
graph TB
    Browser[浏览器] --> FE[Vue 3 前端 :5173]
    FE -->|/api 反代| BE[Spring Boot :8080]

    subgraph 接入层
        BE --> SEC[Spring Security<br/>无状态 Bearer + TTL]
        BE --> AUTH[AuthController]
    end

    subgraph 业务层
        AUTH --> COURSE[课程 / 成员 / 知识点]
        COURSE --> MAT[资料]
        MAT --> INGEST[IngestService]
        BE --> RAG[RagOrchestrator]
        BE --> STUDY[错题 / 复习 / 掌握度]
    end

    subgraph RAG 链路
        INGEST --> EXTRACT[PDFBox / POI<br/>PDF·DOCX·PPTX]
        INGEST --> CHUNK[Chunker<br/>段落优先切片]
        INGEST --> EMBED[EmbeddingClient<br/>bge-m3 1024 维]
        RAG --> HYBRID[HybridRetriever]
        HYBRID --> VS[VectorStore]
        HYBRID --> FTS[MySQL FULLTEXT<br/>ngram]
        RAG --> PROMPT[PromptAssembler]
        RAG --> LLM[LlmClient<br/>Ollama → OpenAI → 全文兜底]
        RAG --> CITE[CitationResolver]
    end

    subgraph 存储
        MySQL[(MySQL 8.4<br/>27 张表)]
        Vector[(chunk_embedding<br/>或 Oracle VECTOR)]
    end

    COURSE --> MySQL
    STUDY --> MySQL
    MAT --> MySQL
    FTS --> MySQL
    VS --> Vector
    EMBED -.HTTP.-> Ollama[[Ollama :11434]]
    LLM -.HTTP.-> Ollama
```

---

## 技术栈

| 层级 | 技术 | 版本 / 说明 |
|------|------|-------------|
| 语言 / 框架 | Java · Spring Boot | 21 / 3.5.4 |
| 安全 | Spring Security | 无状态 Bearer 令牌，进程内表 + TTL（默认 12h） |
| ORM | MyBatis-Plus | 3.5.7，逻辑删除 / 自动填充 |
| 数据库 | MySQL | 8.4，Flyway 管理 7 份迁移 / 27 张表 |
| 向量存储 | MySQL 兜底 / Oracle 23ai | 同一 `VectorStore` 接口，Profile 切换 |
| 嵌入 | bge-m3（1024 维） | Ollama 本地推理；失败默认报错，不做静默降级 |
| 大模型 | qwen2.5:7b / 3b、OpenAI 兼容 | `LlmClient` 抽象 + 三级降级链 |
| 文档解析 | PDFBox 3 / Apache POI 5 | PDF 文本层、DOCX、PPTX |
| 前端 | Vue 3.5 · Vite 6 · Pinia · Element Plus · ECharts | 按需引入 + vendor 分包 |
| 部署 | Docker Compose | MySQL + 后端 + 前端，无 Redis |

---

## 模块说明

| 模块 | 端口 | 说明 |
|------|------|------|
| `frontend` | 5173 | Vue 3 单页应用：登录、课程/资料、智能问答、错题本、复习、统计、社区 |
| `backend` | 8080 | Spring Boot 单体后端，见下方包划分 |
| `mysql` | 3306 | 业务库 + 向量兜底表，Flyway 启动时建表 |
| `ollama`（可选） | 11434 | 本机推理：`bge-m3` 嵌入 + `qwen2.5` 生成 |

后端的包划分：

| 包 | 说明 |
|------|------|
| `controller` | REST 端点（auth / courses / materials / knowledge-points / rag / wrong-book / review / statistics / questions） |
| `service` | 业务编排：课程权限、文档解析、入库、问答落库、错题与掌握度 |
| `rag` | `HybridRetriever`、`PermissionFilter`、`PromptAssembler`、`RagOrchestrator`、`CitationResolver` |
| `llm` | `LlmClient` 抽象、Ollama / OpenAI 实现、三级降级链 |
| `vector` | `EmbeddingClient`、`VectorStore` 双实现与路由 |
| `security` | `TokenService`（带 TTL）、`TokenAuthFilter`、`LoginUser` |
| `domain` / `mapper` / `web` | 实体、MyBatis-Plus Mapper、统一异常出口与 DTO |

---

## 快速启动

### 前置条件

- JDK 21、Maven 3.9+
- Docker Desktop（跑 MySQL；也可用本机 MySQL 改数据源）
- [Ollama](https://ollama.com)：`ollama pull bge-m3 && ollama pull qwen2.5:7b`

### 1. 起全栈

```bash
# 仓库根
cp .env.example .env
docker compose up -d --build

# 确认
docker compose ps
curl -fsS http://localhost:8080/api/health
# {"status":"UP","db":"UP","service":"zhikeban-backend","authenticated":false}
```

> **没有 Ollama 时**：只能验证链路，不能验证效果。启动后端时加
> `EMBEDDING_ALLOW_FALLBACK=true`，嵌入会退化为确定性哈希向量（非语义），
> 生成走全文兜底并返回 `degraded=true`。这是**演示模式**，不要据此评估检索质量。

### 2. 五分钟走通

```bash
BASE=http://localhost:8080/api

# 教师注册 → 登录
curl -s -X POST $BASE/auth/register -H 'Content-Type: application/json' \
  -d '{"username":"teacher01","password":"Passw0rd!","nickname":"张老师"}'
TOKEN=$(curl -s -X POST $BASE/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"teacher01","password":"Passw0rd!"}' | jq -r .token)
AUTH="Authorization: Bearer $TOKEN"

# 建课（返回 id 与 inviteCode）
curl -s -X POST $BASE/courses -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"数据库原理","semester":"2026-2027-1"}'

# 登记资料 → 导入文本（切片 + 嵌入 + 写向量）
curl -s -X POST $BASE/materials -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"courseId":1,"name":"第1章.txt","chapter":"第1章"}'
curl -s -X POST $BASE/materials/1/ingest -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"text":"余弦相似度等于两个向量点积除以模长乘积。","chapter":"第1章"}'

# 提问
curl -s -X POST $BASE/rag/ask -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"courseId":1,"question":"余弦相似度怎么定义？","chatId":null}'
```

> Windows 下 curl 会把命令行参数按 ANSI 代码页转换，中文 JSON 直接写在 `-d` 里会乱码；
> 用 `--data-binary @-` 从 stdin 传，或直接用仓库里的 `tools/e2e/smoke.sh`。

### 3. 一键端到端冒烟

```bash
BASE=http://localhost:8080/api bash tools/e2e/smoke.sh
```

覆盖 14 项断言：注册/登录 → 建课 → 知识点 → 资料入库（切片数、维度）→ 提问（引用、降级）
→ 非成员 403 / 加入后 200 → 错题本 → 复习语义 → 掌握度统计 → 会话历史。

### 4. 访问

| 地址 | 说明 |
|------|------|
| `http://localhost:5173` | 前端 |
| `http://localhost:8080/api/health` | 健康检查（真探数据库，连不上返回 503） |
| `http://localhost:8080/api/rag/ask` | 问答入口 |

### 常见环境问题

- **3306 被本机 MySQL 占用**：在 `.env` 里改 `MYSQL_PORT=13306`，后端走容器内网不受影响。
- **容器连不到本机 Ollama**：Ollama 默认只监听 `127.0.0.1`；compose 已注入
  `OLLAMA_BASE_URL=http://host.docker.internal:11434`。
- **前端构建报 `esbuild ... Access is denied`**（Windows）：esbuild 删临时文件被拒，
  把 `TEMP` 指到工作区内：`TEMP=./.tmp npx vite build`。

---

## 接口概览

所有接口前缀 `/api`。错误体统一为 `{status, error, message}`；`401` 未登录/令牌过期、
`403` 非成员或非教师、`409` 重复提交。

### 认证

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| POST | `/auth/register` | 注册 | ❌ |
| POST | `/auth/login` | 登录，返回 Bearer 令牌 | ❌ |
| POST | `/auth/logout` | 吊销令牌 | ✅ |
| GET | `/auth/me` | 当前用户 | ✅ |

### 课程 / 成员 / 知识点

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| GET | `/courses` | 课程列表 | ✅ |
| POST | `/courses` | 建课（教师 = 登录用户，邀请码服务端生成） | ✅ |
| POST | `/courses/join` | 邀请码加入 | ✅ |
| GET | `/courses/{id}` | 课程详情 | ✅ |
| PUT / PATCH | `/courses/{id}` | 改课程（仅授课教师） | ✅ |
| DELETE | `/courses/{id}` | 逻辑删除（仅授课教师） | ✅ |
| GET | `/courses/{id}/knowledge-points` | 知识点列表（成员） | ✅ |
| POST | `/courses/{id}/knowledge-points` | 新建知识点（教师） | ✅ |

### 资料 / 入库

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| GET | `/materials?courseId=` | 资料列表（含 `chunkCount`，仅成员） | ✅ |
| POST | `/materials` | 登记资料元数据 | ✅ |
| GET | `/materials/{id}` | 详情 | ✅ |
| PUT | `/materials/{id}` | 改元数据（教师或上传者） | ✅ |
| DELETE | `/materials/{id}` | 删除并清切片/向量 | ✅ |
| POST | `/materials/{id}/ingest` | 纯文本 → 切片 → 嵌入 → 向量 | ✅ |
| POST | `/materials/{id}/ingest-file` | PDF/DOCX/PPTX/TXT/MD → 同上（multipart） | ✅ |
| GET | `/materials/{id}/chunks` | 切片预览 | ✅ |

### 智能问答

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| POST | `/rag/ask` | 提问：回答 + 引用 + 降级 + 阶段留痕 | ✅ |
| GET | `/rag/chats?courseId=` | 我的会话列表 | ✅ |
| GET | `/rag/chats/{id}` | 会话详情（只能看自己的） | ✅ |

### 错题 / 复习 / 统计

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| GET | `/wrong-book?courseId=&status=&keyword=` | 错题列表（仅本人） | ✅ |
| POST | `/wrong-book` | 新增错题（关联 1~3 个知识点） | ✅ |
| PUT | `/wrong-book/{id}` | 更新错题 | ✅ |
| DELETE | `/wrong-book/{id}` | 归档错题 | ✅ |
| GET | `/review/today` | 今日到期复习（只读） | ✅ |
| POST | `/review/{id}/complete` | 提交结果（0/1/2） | ✅ |
| POST | `/review/{id}/skip` | 跳过 | ✅ |
| GET | `/statistics/knowledge?courseId=` | 知识点掌握度 | ✅ |

### 社区

| 方法 | 路径 | 说明 | 需登录 |
|------|------|------|--------|
| GET / POST | `/questions` | 帖子列表 / 发帖 | ✅ |
| GET | `/questions/{id}` | 帖子详情 | ✅ |
| GET / POST | `/questions/{id}/answers` | 回复列表 / 回复 | ✅ |
| POST | `/questions/{id}/accept` | 采纳（仅提问者） | ✅ |

---

## 项目亮点

### 混合检索 + RRF 融合

```text
问题 ──┬─ 向量检索 Top8（余弦）
       └─ BM25 检索 Top8（MySQL FULLTEXT ngram）
              ↓
        RRF 去重融合（k=60）→ Top5
```

- **为什么不用分数加权**：余弦相似度和 BM25 分数不同量纲，加权要么归一化、要么拍权重，
  都不可解释；RRF 只用排名，跨度量稳健。
- **两路独立降级**：向量一路挂了（嵌入不可用 / 维度不一致）用全文一路继续，反之亦然，
  只在两路都空时才返回空结果。

### 权限过滤前置，宁空不漏

```text
候选片段 → 课程级白名单 → 资料归属校验 → 成员判定（isMember）
        → 异常时丢弃全部候选（宁可答不出，也不越权）
```

- 入口还有一层 `requireMember`：**入口校验 + 链路过滤**两层，不互相替代；
- `PermissionFilter` 出错时返回空列表而不是放行；`isMember` 是全系统唯一成员判定入口，
  错题、统计复用同一份实现。

### 引用可溯源，回填不冒充

- 模型正文里的 `[n]` 只保留**落在本次检索集合内**的编号，越界编号视为编造直接剔除；
- 模型一个编号都没写时，服务端回填前 3 片，并标 `modelCited=false`——
  前端显示"依据片段（模型未标注）"，**不把"检索到了"伪装成"模型引用了"**；
- 引用的资料名、章节、页码全部来自检索层元数据，模型只负责"指向哪个编号"。

### 三级降级，降级要如实

```text
Ollama 本地模型 → OpenAI 兼容 API → 全文检索直出
       ↑ 都不可用                                   ↑
       └──────── degraded=true + degradeReason ─────┘
```

- 降级**不算失败**：链路继续，答案照出，但 `degraded` 与原因必须带回前端；
- 早期实现在 `onErrorResume` 分支里用了兜底却返回 `degraded=false`，等于让调用方
  误以为答案来自模型——这类"静默降级"在本项目里被当作 bug 修掉。

### 文档入库：先嵌入，再落库

```text
文件 → PDFBox/POI 抽文本 → 段落优先切片（500 字 / 重叠 64）
     → 逐片嵌入（失败即停，库里不留半截数据）
     → 物理删旧切片 + 清旧向量 → 写新切片 → upsert 向量
```

- 切片是**段落优先**：短段装进同一片，单段超长才退化为定长窗口并保留重叠，
  避免把"同一主题"硬切成两半；
- 重新入库是**覆盖**而不是追加：先物理删除旧切片（不是逻辑删除，否则旧向量还能召回），
  再整批写入；
- 嵌入默认**不允许哈希兜底**：Ollama 不可用时入库直接 503，而不是悄悄退化成
  "看起来能搜、其实是字符哈希"。

### 并发与状态

- `RagOrchestrator` 是单例但**无状态**：每次调用新建 trace 列表并随返回值返回，
  不再用 `synchronized` 把全站问答串行，也不会出现"A 的留痕被 B 覆盖"；
- 令牌带 TTL，过期惰性清理；没登录返回 401（不是 403），前端据此清令牌并回登录页。

### 幂等与一致性

- 切片自然键 `(material_id, chunk_index)`，向量以 `chunk_id` 为唯一键，重跑是覆盖；
- 复习完成/跳过用**条件更新**（`WHERE status = 0`），影响 0 行返回 409，
  重复提交不重复计分；
- 错题入库按 `(user_id, course_id, source_type, source_id)` 去重，同一来源只记一次。

---

## 实测验证

> 下表的数字都能在仓库里复现：`mvn test`、`tools/e2e/smoke.sh`、`backend/target/site/jacoco/`。

### 端到端（真实 MySQL + 真实 HTTP）

| # | 环节 | 结果 |
|---|------|------|
| 1 | 注册 / 登录 / 令牌 | ✅ 401 语义正确，过期令牌被拒 |
| 2 | 建课 / 邀请码 | ✅ 邀请码服务端生成，教师字段不可伪造 |
| 3 | 加入课程 | ✅ 非成员提问 403 → 加入后 200 |
| 4 | 文本入库 | ✅ 切片数、维度回显一致，`parseStatus=1` |
| 5 | 文件入库（multipart） | ✅ TXT/MD 实测；PDF/DOCX/PPTX 由单测生成真文件验证 |
| 6 | 提问 | ✅ 引用卡片、`degraded`、六阶段留痕 |
| 7 | 会话历史 | ✅ 只能看自己的会话 |
| 8 | 错题 / 复习 / 统计 | ✅ 错题入库、知识点掌握度聚合 |

完整断言见 `tools/e2e/smoke.sh`（14 项）。

### 自动化测试

```bash
cd backend && mvn test
```

- **340 个测试**（334 执行 + 6 个 Testcontainers 用例按环境跳过），全部通过；
- 行覆盖 **89.8%**、分支 **76.5%**（JaCoCo：`backend/target/site/jacoco/index.html`）；
- 单元测试全部离线：Mockito 打桩 + JDK 自带 `HttpServer` 桩，不连库、不打外网。

### 真库集成测试（6 个用例）

```bash
# 方式一：Testcontainers 自动起 mysql:8.4（CI / 有 Docker）
mvn test -Dtest=MySqlContainerIntegrationTest

# 方式二：连现成的 MySQL
docker run -d --name zhikeban-it -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=zhikeban \
  -p 13306:3306 mysql:8.4
mvn test -Dtest=MySqlExternalIntegrationTest \
  -Dit.mysql.url="jdbc:mysql://127.0.0.1:13306/zhikeban?useSSL=false&allowPublicKeyRetrieval=true" \
  -Dit.mysql.user=root -Dit.mysql.password=root
```

覆盖：Flyway 7 份迁移建出 **27 张表**、`FULLTEXT ... WITH PARSER ngram` 中文召回、
`chunk_embedding` upsert 与余弦排序、入库链路落库、健康检查。已用 MySQL 8.4.11 实跑通过。

### 前端构建

```bash
cd frontend && TEMP=./.tmp npx vite build
```

按需引入后：入口 **13.53 kB**（gzip 4.72）、CSS 160.58 kB、ECharts 499.29 kB。

---

## 踩坑与修复记录

> 开发与联调中真实遇到并修掉的问题，按严重程度排序。

### 1. RAG 编排单例共享状态 → 全站问答串行（P0）

**现象**：`RagOrchestrator` 上加了 `synchronized`，单次生成约 5 秒，理论上全站吞吐只有约 0.2 QPS；
且 `traces` 是实例字段，并发时 A 的链路留痕会被 B 覆盖。

**根因**：把"单次调用的中间数据"放在了单例 Bean 的字段里，用锁去保护它——锁保护了正确性，却牺牲了并发。

**修复**：`traces` 改为方法局部变量，随 `RagResult` 返回；去掉 `synchronized`。补了 8 线程并发回归测试。

### 2. 课程/资料没有归属校验 → 任意登录用户可改删别人的数据（P0）

**现象**：`PUT/DELETE /api/courses/{id}`、`/api/materials/{id}` 只要求"已登录"，
任何学生都能改删别人的课程和资料；`GET /api/materials` 还能读到所有课程的资料。

**根因**：授权只做到"认证"这一层，把"是不是这门课的人"留给了不存在的下一层；
而 `CourseService.create` 还信任请求体里的 `teacherId`，可以直接把课程挂到别人名下。

**修复**：课程改删限授课教师；资料改删限教师或上传者；资料列表必须带 `courseId` 并校验成员；
建课的教师恒为登录用户、邀请码服务端生成。

### 3. `course_member` 没有任何写入口 → 权限模型不可达（P0）

**现象**：非教师用户永远不是课程成员，加入课程只能手工插库。

**根因**：只实现了"成员判定"，没有实现"成为成员"。

**修复**：补 `POST /api/courses/join`（邀请码、大小写不敏感、过期/停用校验、幂等）。

### 4. 未认证返回 403 而不是 401 → 前端识别不到登录过期（P1）

**现象**：令牌过期后接口返回 403，前端拦截器只对 401 清令牌，用户卡在"没有权限"的死循环里。

**根因**：Spring Security 默认对匿名请求走 `AccessDeniedException`，没有配 `AuthenticationEntryPoint`。

**修复**：补 401/403 两个 JSON 出口；匿名请求走 401。

### 5. 匿名令牌被当成"已登录"（P1）

**现象**：`/api/health` 在无令牌时返回 `"authenticated": true`。

**根因**：`AnonymousAuthenticationToken.isAuthenticated()` 也是 `true`，只判 `isAuthenticated()` 不够。

**修复**：显式排除匿名令牌。这个 bug 是**真正启动服务后 curl 才发现的**，单测里构造的上下文没有匿名令牌。

### 6. 令牌没有过期时间（P1）

**现象**：令牌存在 `ConcurrentHashMap` 里，签发后永久有效，泄露无法自然失效。

**修复**：加 TTL（默认 12 小时）+ 惰性清理；仍是进程内表，多实例不共享（见"局限"）。

### 7. CORS 全开且允许凭证（P1）

**现象**：`allowedOriginPatterns("*")` + `allowCredentials(true)`，任意站点都能带凭证跨域。

**修复**：改白名单（可配置），`allowCredentials=false`——令牌走 `Authorization` 头，不依赖 Cookie。

### 8. 嵌入失败静默退化为哈希向量（P1）

**现象**：Ollama 挂掉后系统继续"正常"检索，但语义检索已经失效，除了一行 WARN 没有任何信号。

**修复**：默认 `EMBEDDING_ALLOW_FALLBACK=false`，失败即抛；离线演示才显式打开。

### 9. 健康检查恒为 UP（P1）

**现象**：数据库断了 `/api/health` 仍返回 200 UP，而 compose 拿它当 readiness。

**修复**：真探 `DataSource`，连不上返回 503 + `db=DOWN`。

### 10. 向量检索召回已删除的切片（P1）

**现象**：切片逻辑删除后，`chunk_embedding` 里对应的向量仍能被召回——因为检索 SQL 用的是
`LEFT JOIN material_chunk` 且没过滤 `deleted`。

**修复**：改内连接并过滤 `material_chunk.deleted` / `material.deleted`；入库改物理删除旧切片；
检索加 5 万行扫描上限。

### 11. 错题本缺知识点端点 → 功能不可达（P1）

**现象**：错题入库要求 `kpIds` 非空，但系统里没有知识点的实体、Mapper 和端点。

**修复**：补 `knowledge_point` 的实体/Mapper/Service/端点（成员可读、教师可写）。

### 12. 环境类坑（不影响代码，但必踩）

- **Windows curl 中文乱码**：curl.exe 按 ANSI 代码页转换 argv，中文写进 `-d` 会变乱码；
  改从 stdin 传（`--data-binary @-`），`tools/e2e/smoke.sh` 就是这么做的。
- **esbuild 删临时文件被拒**：Windows 上 `vite build` 报 `Access is denied`，把 `TEMP` 指到工作区内即可。
- **Testcontainers 连不上 Docker Desktop**：本机 npipe 返回 400，改用"外部 MySQL"模式跑集成测试；
  容器模式代码保留，CI 可用。
- **3306 端口冲突**：本机 MySQL 占 3306 时 compose 的 mysql 起不来，改 `MYSQL_PORT`。

---

## 性能观察

> 数字来自单机实测记录（Windows + Docker Desktop + 本机 Ollama），**本轮未复测**，只做量级参考。

| 阶段 | 耗时 |
|------|------|
| 混合检索（向量 + BM25 → RRF） | 228 ms |
| 权限过滤 | 7 ms |
| 提示词组装 | 7 ms |
| 大模型生成（qwen2.5:7b，本机） | 5397 ms |
| 引用回填 | 1 ms |
| **端到端** | **约 5.6 s** |

结论很直白：**瓶颈在生成，不在检索**——检索只占端到端 4%。要改善体验，该做的是流式输出、
模型量化或换更小的模型，而不是继续优化检索。

**没有做压测**：问答链路受本机模型推理速度支配，压测数字没有参考意义，本项目不提供 QPS。

---

## 局限与未覆盖

- **扫描版 PDF 抽不出文本**：只读文本层，需要先 OCR（本项目不做 OCR）。
- **不支持旧版 `.doc` / `.ppt`**：白名单是 pdf / docx / pptx / txt / md / csv。
- **切片是启发式**：段落优先 + 定长窗口兜底，不是语义分句；长段落跨节时仍可能切断。
- **令牌是进程内表**：有 TTL，但重启失效、多实例不共享；生产应换 Redis 或 JWT。
- **MySQL 向量检索是应用层余弦 + 全表扫描**：单次上限 5 万行，适合课程级语料，不适合大库。
- **Oracle 路径未复测**：默认路径只验证 MySQL 兜底实现；Oracle 侧代码保留，需自行起实例验证。
- **未压测、未做长稳**：没有 QPS / 并发数据。
- **真实大文件未验证**：解析器只用程序生成的小文件验证过正确性，没有跑过 176 页课件。

---

## 项目结构

```text
zhikeban/
├── backend/                      Spring Boot 后端
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/zhikeban/bishe/
│       │   ├── config/           Security、Clock、领域 Bean
│       │   ├── controller/       REST 端点
│       │   ├── service/          课程权限、文档解析、入库、问答、错题与掌握度
│       │   ├── rag/              混合检索、权限过滤、提示词、编排、引用
│       │   ├── llm/              LlmClient 与三级降级链
│       │   ├── vector/           VectorStore 双实现与嵌入客户端
│       │   ├── security/         令牌与过滤器
│       │   └── domain/ mapper/ web/
│       ├── main/resources/db/migration/{mysql,oracle}/   Flyway 迁移
│       └── test/java/.../integration/                    真库集成测试（两种模式）
├── frontend/                     Vue 3 前端（8 个页面）
│   └── src/{views,stores,api,router,utils}
├── tools/
│   ├── e2e/smoke.sh              14 项端到端断言
│   └── experiment/               RAG 小样本对照实验
├── docker-compose.yml            全栈编排（MySQL / 后端 / 前端）
├── schema.sql                    人读 DDL（与 Flyway 表名集合一致）
└── LICENSE                       MIT
```

---

## License

MIT
