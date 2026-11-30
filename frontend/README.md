# 前端（`frontend/`）—— Vue 3 + Vite + Pinia + Element Plus + ECharts

> 单页应用，八个页面：智能问答 / 课程资料 / 问答社区 / 错题本 / 今日复习 / 学情统计 / 骨架自查 / 登录注册。
>
> Element Plus 与 ECharts 均**按需引入**，入口 JS 13.5 kB（gzip 4.7 kB）。

## 怎么起

```bash
cd frontend
npm install          # node_modules 已装好时可跳过
npm run dev          # 开发服务器 http://localhost:5173
```

构建：

```bash
# Windows 本机：esbuild 删临时文件会被拒，必须把 TEMP 指到工作区内
TEMP=./.tmp npx vite build

# Linux / macOS / CI
npm run build
```

## 页面与路由

| 路由 | 文件 | 内容 |
| --- | --- | --- |
| `/` | `views/HomeView.vue` | 后端探活 + ECharts 就位检查 |
| `/login` | `views/LoginView.vue` | 登录 / 注册；成功回 `?redirect=`，否则去 `/ask` |
| `/courses` | `views/CoursesView.vue` | 课程列表、新建课程、**邀请码加入课程**、资料登记、**导入文本 / 查看切片** |
| `/questions` | `views/QuestionsView.vue` | 问答社区（发帖 / 回复 / 采纳） |
| `/ask` | `views/AskView.vue` | 智能问答：提问、引用卡片、降级提示、链路留痕、历史会话 |
| `/wrong-book` | `views/WrongBookView.vue` | 错题本：筛选、录入/编辑、归档；知识点为空时引导创建 |
| `/review` | `views/ReviewView.vue` | 今日复习：仍不会（重置周期，需确认）/ 模糊 / 已掌握 / 跳过 |
| `/stats` | `views/StatsView.vue` | 学情统计：各知识点掌握度横向柱状图（ECharts 按需） |

路由懒加载，每条页面独立分包；守卫只做"有没有令牌"的粗判，**真正的授权在后端**。

## 状态桶

| 文件 | 职责 |
| --- | --- |
| `stores/app.js` | 登录态、令牌、后端探活 |
| `stores/course.js` | 课程 / 资料 / 社区 / 资料导入（`joinCourse`、`ingestMaterial`、`loadChunks`、`chunkCounts`） |
| `stores/rag.js` | 问答会话：`chats`、`messages`、`answer`、`ask/loadChats/loadChat` |
| `stores/study.js` | 错题本 / 今日复习 / 学情统计 / 知识点（`loadWrongBooks`、`completeReview`、`loadStats`） |

`rag` 与 `course` / `study` 分开：问答是一次性会话状态，学习数据跟着登录用户走，登出时整体 `$reset()`。

## 与后端的对接

- 开发期 `/api` 由 `vite.config.js` 代理到 `http://localhost:8080`（可用 `VITE_API_TARGET` 覆盖）。
- axios 实例见 `src/api/index.js`：自动带 `Authorization: Bearer <token>`，401 清令牌；**默认 10s 超时**。
- 长请求单独放宽：问答 **180s**（`stores/rag.js`），资料导入 **120s**（`stores/course.js`）。

调用的接口：

```
POST /api/auth/register|login|logout      GET /api/auth/me
GET|POST /api/courses                     PUT|PATCH|DELETE /api/courses/{id}
POST /api/courses/join                    { inviteCode } → { courseId, name, role, joined }
GET|POST /api/courses/{id}/knowledge-points              （新建仅授课教师）
GET|POST /api/materials                   GET|PUT|DELETE /api/materials/{id}
POST /api/materials/{id}/ingest           { text, chapter } → { chunks, embedded, dim, charCount, parseStatus }
GET  /api/materials/{id}/chunks           → { count, chunks:[{ id, chunkIndex, chapter, pageNo, preview }] }
GET|POST /api/questions                   …/answers  …/accept
GET|POST|PUT|DELETE /api/wrong-book       （列表支持 courseId / status / keyword）
GET  /api/review/today                    POST /api/review/{taskId}/complete|skip
GET  /api/statistics/knowledge?courseId=  → { courseId, userId, points:[{ kpId, mastery }] }
POST /api/rag/ask                         { courseId, question, chatId } → 回答（timeout 180s）
GET  /api/rag/chats?courseId=             GET /api/rag/chats/{id}
```

错误体统一为 `{ status, error, message }`，页面用 `errText(e)` 取 `message` 弹 `ElMessage.error`；
403 = 非课程成员 / 非教师，409 = 复习任务重复提交。

## 构建优化（实测）

| 产物 | 优化前 | 优化后 |
| --- | --- | --- |
| 入口 `index-*.js` | **1,117.82 kB**（Element Plus 全量在入口） | **13.53 kB**（gzip 4.73 kB） |
| ECharts | 1,037.66 kB（随首页分包） | 499.29 kB（`vendor-echarts`，按需注册 Bar/Line/Grid/Tooltip/Canvas） |
| Element Plus | 含在入口里 | 814.55 kB（`vendor-element`，按需组件 + 按需样式） |
| 样式 `*.css` | 361.21 kB（`element-plus/dist/index.css`） | 160.58 kB（按需组件样式） |
| 单 chunk 最大值 | 1,117.82 kB | 814.55 kB |

做法：

1. `unplugin-vue-components` + `unplugin-auto-import` 按需注册组件与 `ElMessage`/`ElMessageBox`，
   样式用 `importStyle: 'css'` 随组件插入；语言包由 `App.vue` 的 `ElConfigProvider` 提供。
2. ECharts 走 `echarts/core`，只 `use` 用到的图表与组件（见 `src/utils/echarts.js`）。
3. `manualChunks` 把 `vue` 运行时、`element-plus`、`echarts` 拆成独立 vendor chunk，业务改动不影响大包哈希。

> 说明：`vendor-element` 仍有 814 kB —— 这是 `el-table` / `el-select` / `el-dialog` 等重组件本身，
> 已经不再包含未使用的组件（构建产物里没有 `el-cascader` / `el-tree` 的样式）。

## 目录结构

```
frontend/
├── package.json
├── vite.config.js                  ← 按需引入 + 手动分包
├── index.html
└── src/
    ├── main.js                     ← 入口（Vue + Pinia，不再全量注册 Element Plus）
    ├── App.vue                     ← 顶栏导航 / 登录态 / ElConfigProvider 语言包
    ├── api/index.js                ← axios 实例 + errText
    ├── router/index.js             ← 8 条路由 + 令牌守卫
    ├── stores/{app,course,rag,study}.js
    ├── utils/echarts.js            ← ECharts 按需注册
    ├── components/HealthChart.vue  ← ECharts 就位检查
    └── views/{Home,Login,Courses,Questions,Ask,WrongBook,Review,Stats}View.vue
```

## 已知边界

- 资料列表的「切片数」来自后端 `GET /api/materials` 返回的 `chunkCount`（一次分组查询算出），
  `ingest` / `chunks` 返回后再就地校准；后端未返回时显示 `—`。
- 前端不做上传落地：资料原文件解析由使用者导出为纯文本后粘贴导入（后端只收纯文本）。
- `HomeView` 的 ECharts 就位检查仍会加载 `vendor-echarts`；如果不需要这个自检页，
  把 `/` 的默认落地页改成 `/ask` 可再省 500 kB。
- `node_modules/`、`dist/`、`.tmp/` 均不入库。
