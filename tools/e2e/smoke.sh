#!/usr/bin/env bash
# ============================================================================
# 端到端冒烟：注册 → 建课 → 知识点 → 资料入库 → 提问 → 学生加入 → 错题/复习/统计
# ----------------------------------------------------------------------------
# 用法：
#   BASE=http://127.0.0.1:8080/api bash tools/e2e/smoke.sh
#
# 前置：
#   · 后端已起（默认 8080），且数据库可用；
#   · 若本机没有 Ollama，启动后端时加 EMBEDDING_ALLOW_FALLBACK=true，
#     否则资料入库会因嵌入不可用而返回 503（这是刻意设计的"响亮失败"）。
#
# 说明：
#   · 所有 JSON 体都经 stdin 传给 curl（--data-binary @-）。Windows 下 curl.exe 会
#     按 ANSI 代码页转换命令行参数，中文直接写在 -d 里会变成乱码。
#   · 用户名带时间戳后缀，可反复运行。
# ============================================================================
set -euo pipefail

BASE="${BASE:-http://127.0.0.1:8080/api}"
SUFFIX="$(date +%s)"
TEACHER="t${SUFFIX}"
STUDENT="s${SUFFIX}"
PASSWORD="Passw0rd!"

pass=0
fail=0
note() { printf '%s\n' "$*"; }
ok()   { pass=$((pass + 1)); note "  ✅ $*"; }
bad()  { fail=$((fail + 1)); note "  ❌ $*"; }

json_get() {
  python -c "import sys,json;d=json.load(sys.stdin);print(d$1)" 2>/dev/null
}

# post <path> <json> [authorization-header]
post() {
  local path="$1" body="$2" auth="${3:-}"
  local args=(-s -X POST "$BASE$path" -H 'Content-Type: application/json' --data-binary @-)
  [ -n "$auth" ] && args+=(-H "$auth")
  printf '%s' "$body" | curl "${args[@]}"
}

get() {
  local path="$1" auth="${2:-}"
  local args=(-s "$BASE$path")
  [ -n "$auth" ] && args+=(-H "$auth")
  curl "${args[@]}"
}

http_code() {
  local method="$1" path="$2" body="$3" auth="${4:-}"
  local args=(-s -o /dev/null -w '%{http_code}' -X "$method" "$BASE$path"
              -H 'Content-Type: application/json')
  [ -n "$auth" ] && args+=(-H "$auth")
  printf '%s' "$body" | curl "${args[@]}" --data-binary @-
}

# ── 1. 教师注册 / 登录 ─────────────────────────────────────────────────────
note "① 教师注册 / 登录（$TEACHER）"
post /auth/register "{\"username\":\"$TEACHER\",\"password\":\"$PASSWORD\",\"nickname\":\"张老师\"}" >/dev/null
TEACHER_TOKEN="$(post /auth/login "{\"username\":\"$TEACHER\",\"password\":\"$PASSWORD\"}" | json_get "['token']")"
[ -n "$TEACHER_TOKEN" ] && ok "拿到令牌" || { bad "登录失败"; exit 1; }
AUTH_T="Authorization: Bearer $TEACHER_TOKEN"

# ── 2. 建课 + 知识点 ───────────────────────────────────────────────────────
note "② 建课 / 建知识点"
COURSE="$(post /courses "{\"name\":\"数据库原理\",\"semester\":\"2026-2027-1\"}" "$AUTH_T")"
COURSE_ID="$(printf '%s' "$COURSE" | json_get "['id']")"
INVITE="$(printf '%s' "$COURSE" | json_get "['inviteCode']")"
[ -n "$COURSE_ID" ] && ok "课程 id=$COURSE_ID 邀请码=$INVITE" || { bad "建课失败：$COURSE"; exit 1; }

KP="$(post "/courses/$COURSE_ID/knowledge-points" \
  '{"name":"余弦相似度","description":"向量相似度度量"}' "$AUTH_T")"
KP_ID="$(printf '%s' "$KP" | json_get "['id']")"
[ -n "$KP_ID" ] && ok "知识点 id=$KP_ID" || bad "建知识点失败：$KP"

# ── 3. 资料入库 ───────────────────────────────────────────────────────────
note "③ 资料登记 + 文本入库（切片 / 嵌入 / 向量）"
MATERIAL="$(post /materials \
  "{\"courseId\":$COURSE_ID,\"name\":\"第1章.txt\",\"chapter\":\"第1章\"}" "$AUTH_T")"
MATERIAL_ID="$(printf '%s' "$MATERIAL" | json_get "['id']")"

INGEST="$(post "/materials/$MATERIAL_ID/ingest" \
  '{"text":"余弦相似度等于两个向量的点积除以模长乘积，取值范围是负一到一。\n\n数据库事务具有 ACID 四个特性：原子性、一致性、隔离性、持久性。","chapter":"第1章"}' \
  "$AUTH_T")"
CHUNKS="$(printf '%s' "$INGEST" | json_get "['chunks']")"
DIM="$(printf '%s' "$INGEST" | json_get "['dim']")"
[ -n "$CHUNKS" ] && ok "写入切片 $CHUNKS 片，维度 $DIM" || bad "入库失败：$INGEST"

LIST="$(get "/materials?courseId=$COURSE_ID" "$AUTH_T")"
COUNT="$(printf '%s' "$LIST" | python -c 'import sys,json;print(json.load(sys.stdin)[0]["chunkCount"])' 2>/dev/null || echo '?')"
[ "$COUNT" = "$CHUNKS" ] && ok "列表回显 chunkCount=$COUNT" || bad "chunkCount 不一致：$COUNT != $CHUNKS"

# ── 4. 教师提问 ───────────────────────────────────────────────────────────
note "④ 教师提问（向量 + BM25 → RRF → 权限 → 生成 → 引用）"
ASK="$(post /rag/ask \
  "{\"courseId\":$COURSE_ID,\"question\":\"余弦相似度的定义是什么？\",\"chatId\":null}" "$AUTH_T")"
DEGRADED="$(printf '%s' "$ASK" | json_get "['degraded']")"
CITES="$(printf '%s' "$ASK" | python -c 'import sys,json;print(len(json.load(sys.stdin)["citations"]))' 2>/dev/null || echo 0)"
CHAT_ID="$(printf '%s' "$ASK" | json_get "['chatId']")"
[ -n "$CHAT_ID" ] && ok "会话 id=$CHAT_ID，引用 $CITES 条，degraded=$DEGRADED" || bad "提问失败：$ASK"

# ── 5. 学生：非成员被拒 → 加入 → 可问 ────────────────────────────────────
note "⑤ 学生加入课程前后的权限"
post /auth/register "{\"username\":\"$STUDENT\",\"password\":\"$PASSWORD\",\"nickname\":\"小李\"}" >/dev/null
STUDENT_TOKEN="$(post /auth/login "{\"username\":\"$STUDENT\",\"password\":\"$PASSWORD\"}" | json_get "['token']")"
AUTH_S="Authorization: Bearer $STUDENT_TOKEN"

CODE_BEFORE="$(http_code POST /rag/ask \
  "{\"courseId\":$COURSE_ID,\"question\":\"ACID 是什么？\"}" "$AUTH_S")"
[ "$CODE_BEFORE" = "403" ] && ok "加入前提问被拒 403" || bad "加入前应为 403，实际 $CODE_BEFORE"

JOIN="$(post /courses/join "{\"inviteCode\":\"$INVITE\"}" "$AUTH_S")"
JOINED="$(printf '%s' "$JOIN" | json_get "['joined']")"
[ "$JOINED" = "True" ] && ok "邀请码加入成功" || bad "加入失败：$JOIN"

CODE_AFTER="$(http_code POST /rag/ask \
  "{\"courseId\":$COURSE_ID,\"question\":\"ACID 是什么？\"}" "$AUTH_S")"
[ "$CODE_AFTER" = "200" ] && ok "加入后提问 200" || bad "加入后应为 200，实际 $CODE_AFTER"

# ── 6. 错题 / 复习 / 统计 ────────────────────────────────────────────────
note "⑥ 错题本 / 今日复习 / 学情统计"
WRONG_ID="$(post /wrong-book \
  "{\"courseId\":$COURSE_ID,\"questionContent\":\"ACID 指什么？\",\"myAnswer\":\"原子性\",\"rightAnswer\":\"原子性一致性隔离性持久性\",\"masteryMark\":\"模糊\",\"kpIds\":[$KP_ID]}" \
  "$AUTH_S" | json_get "['id']")"
[ -n "$WRONG_ID" ] && ok "错题 id=$WRONG_ID" || bad "新增错题失败"

WRONG_LIST="$(get "/wrong-book?courseId=$COURSE_ID" "$AUTH_S")"
WRONG_COUNT="$(printf '%s' "$WRONG_LIST" | python -c 'import sys,json;print(len(json.load(sys.stdin)))' 2>/dev/null || echo 0)"
[ "$WRONG_COUNT" -ge 1 ] && ok "错题列表 $WRONG_COUNT 条" || bad "错题列表为空"

TODAY="$(get /review/today "$AUTH_S")"
TASK_COUNT="$(printf '%s' "$TODAY" | python -c 'import sys,json;print(len(json.load(sys.stdin)))' 2>/dev/null || echo 0)"
# ★ 复习节点是 1/2/4/7/15/30 天：今天新增的错题，首个任务排在**明天**，
#   所以"今日复习"为 0 是正确行为，不是 bug。
if [ "$TASK_COUNT" -eq 0 ]; then
  ok "今日无到期任务（首个节点在明天，符合 1/2/4/7/15/30 天策略）"
else
  ok "今日复习任务 $TASK_COUNT 条"
  TASK_ID="$(printf '%s' "$TODAY" | python -c 'import sys,json;print(json.load(sys.stdin)[0]["id"])')"
  post "/review/$TASK_ID/complete" '{"result":2}' "$AUTH_S" >/dev/null
  CODE_RECOMPLETE="$(http_code POST "/review/$TASK_ID/complete" '{"result":2}' "$AUTH_S")"
  [ "$CODE_RECOMPLETE" = "409" ] && ok "重复提交返回 409（不重复计分）" \
    || bad "重复提交应为 409，实际 $CODE_RECOMPLETE"
fi

STATS="$(get "/statistics/knowledge?courseId=$COURSE_ID" "$AUTH_S")"
POINTS="$(printf '%s' "$STATS" | python -c 'import sys,json;print(len(json.load(sys.stdin)["points"]))' 2>/dev/null || echo 0)"
[ "$POINTS" -ge 1 ] && ok "知识点掌握度 $POINTS 项" || bad "统计为空：$STATS"

# ── 7. 会话历史 ───────────────────────────────────────────────────────────
note "⑦ 会话历史"
CHATS="$(get "/rag/chats?courseId=$COURSE_ID" "$AUTH_T")"
CHAT_COUNT="$(printf '%s' "$CHATS" | python -c 'import sys,json;print(len(json.load(sys.stdin)))' 2>/dev/null || echo 0)"
[ "$CHAT_COUNT" -ge 1 ] && ok "教师会话 $CHAT_COUNT 个" || bad "会话列表为空"

# ── 汇总 ─────────────────────────────────────────────────────────────────
note ""
note "──────────────────────────────"
note "通过 $pass 项，失败 $fail 项"
[ "$fail" -eq 0 ] || exit 1
