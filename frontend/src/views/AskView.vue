<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useCourseStore } from '../stores/course'
import { useRagStore } from '../stores/rag'
import { errText } from '../api'

/**
 * 智能问答页（`/ask`）—— RAG 链路的**唯一用户入口**。
 *
 * ★ 契约（后端冻结）：
 *   `POST /api/rag/ask`：`{courseId, question, chatId}` → `{chatId, messageId, content,
 *   citations[], degraded, degradeReason, traces[]}`；该请求单独设 180s 超时。
 *   `GET  /api/rag/chats?courseId=` / `GET /api/rag/chats/{id}`：会话列表与回显。
 * ★ 引用卡片：`materialName / chapter / pageNo / snippet`；
 *   `modelCited === false` 的条目要明确标注「依据片段（模型未标注）」——
 *   它是服务端回填的检索结果，不是模型自己指认的出处，不能混为一谈。
 * ★ 前端只做展示，不推断字段：字段名与契约逐字一致。
 */
const courseStore = useCourseStore()
const rag = useRagStore()

const courseId = ref(null)
const question = ref('')
/** 消息容器（新消息后滚到底部）。 */
const msgBox = ref(null)

const canAsk = computed(
  () => !!courseId.value && question.value.trim().length > 0 && !rag.loading
)

/** 时间戳（契约里是 `2026-11-30T15:20:00`，无时区）→ `2026-11-30 15:20`。 */
function fmtTime(value) {
  if (!value) return ''
  return String(value).slice(0, 16).replace('T', ' ')
}

/** 该条消息是否有可展示的引用（user 消息的 citations 是 null）。 */
function hasCitations(message) {
  return Array.isArray(message?.citations) && message.citations.length > 0
}

/** 引用来源标题：资料名优先，缺失时退到 materialId。 */
function citationTitle(c) {
  if (c?.materialName) return c.materialName
  return c?.materialId != null ? `资料#${c.materialId}` : '未知资料'
}

/** 首屏：拉课程，默认选第一门。 */
async function bootstrap() {
  try {
    await courseStore.loadCourses()
  } catch (e) {
    ElMessage.error(errText(e))
    return
  }
  if (!courseStore.courses.length) {
    return
  }
  courseId.value = courseStore.courses[0].id
  await switchCourse(courseId.value)
}

/** 切课程：清空当前会话，再拉该课程的历史会话。 */
async function switchCourse(id) {
  rag.selectCourse(id)
  try {
    await rag.loadChats()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/** 刷新侧栏会话列表。 */
async function refreshChats() {
  try {
    await rag.loadChats()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/** 新建会话（不立刻发请求，只清上下文）。 */
function newConversation() {
  rag.newConversation()
  question.value = ''
}

/** 打开历史会话。 */
async function openChat(chat) {
  if (chat?.id === rag.chatId && rag.messages.length) {
    return
  }
  try {
    await rag.loadChat(chat.id)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/** 提问。 */
async function submit() {
  if (!courseId.value) {
    return ElMessage.warning('请先选择课程')
  }
  if (!question.value.trim()) {
    return ElMessage.warning('问题不能为空')
  }
  try {
    await rag.ask(question.value)
    question.value = ''
  } catch (e) {
    // 403 = 非课程成员（契约约定），其余按后端 message 展示
    ElMessage.error(errText(e))
  }
}

/** 新消息后滚到底部。 */
watch(
  () => rag.messages.length,
  async () => {
    await nextTick()
    if (msgBox.value) {
      msgBox.value.scrollTop = msgBox.value.scrollHeight
    }
  }
)

onMounted(bootstrap)
</script>

<template>
  <div>
    <!-- 顶部：课程 + 当前会话 -->
    <el-card shadow="never">
      <div class="topbar">
        <span class="label">课程</span>
        <el-select
          v-model="courseId"
          placeholder="选择课程"
          style="width: 240px"
          @change="switchCourse"
        >
          <el-option v-for="c in courseStore.courses" :key="c.id" :label="c.name" :value="c.id" />
        </el-select>

        <el-tag v-if="rag.chatId" size="small" type="success">会话 #{{ rag.chatId }}</el-tag>
        <el-tag v-else size="small" type="info">新会话</el-tag>

        <el-button size="small" :disabled="!courseId" @click="newConversation">新建会话</el-button>
        <el-button size="small" :loading="rag.chatsLoading" :disabled="!courseId" @click="refreshChats">
          刷新会话
        </el-button>

        <span class="hint">回答只依据所选课程的资料，并带引用出处</span>
      </div>
    </el-card>

    <el-row :gutter="16" style="margin-top: 16px">
      <!-- 对话区 -->
      <el-col :span="17">
        <el-card>
          <template #header>
            <strong>智能问答</strong>
            <el-tag type="info" size="small" style="margin-left: 8px">RAG · 检索增强</el-tag>
          </template>

          <el-alert
            v-if="rag.degraded"
            type="warning"
            show-icon
            :closable="false"
            :title="`已降级：${rag.degradeReason}`"
            style="margin-bottom: 12px"
          />

          <el-empty
            v-if="!rag.inConversation && !rag.loading"
            :description="courseId ? '选好了课，问点什么吧' : '请先选择一门课程'"
            :image-size="80"
          />

          <div v-else ref="msgBox" class="messages">
            <div v-for="(m, i) in rag.messages" :key="m.id ?? i" class="msg" :class="m.role">
              <div class="msg-meta">
                <el-tag size="small" :type="m.role === 'user' ? 'info' : 'success'">
                  {{ m.role === 'user' ? '我' : '助教' }}
                </el-tag>
                <span class="time">{{ fmtTime(m.createdAt) }}</span>
              </div>
              <div class="bubble">{{ m.content }}</div>

              <div v-if="hasCitations(m)" class="citations">
                <div class="citations-title">引用（{{ m.citations.length }}）</div>
                <div v-for="(c, ci) in m.citations" :key="ci" class="citation">
                  <div class="citation-head">
                    <span class="idx">[{{ ci + 1 }}]</span>
                    <strong>{{ citationTitle(c) }}</strong>
                    <span v-if="c.chapter" class="meta">· {{ c.chapter }}</span>
                    <span v-if="c.pageNo != null" class="meta">· 第 {{ c.pageNo }} 页</span>
                    <el-tag
                      v-if="c.modelCited === false"
                      size="small"
                      type="warning"
                      style="margin-left: 8px"
                    >
                      依据片段（模型未标注）
                    </el-tag>
                  </div>
                  <div v-if="c.snippet" class="snippet">{{ c.snippet }}</div>
                </div>
              </div>
            </div>
          </div>

          <el-skeleton v-if="rag.loading" :rows="3" animated style="margin-top: 12px" />

          <el-collapse v-if="rag.traces.length" style="margin-top: 12px">
            <el-collapse-item title="链路留痕" name="traces">
              <el-table :data="rag.traces" size="small" style="width: 100%">
                <el-table-column prop="label" label="阶段" width="140" />
                <el-table-column prop="stage" label="stage" width="120" />
                <el-table-column label="ok" width="70">
                  <template #default="{ row }">
                    <el-tag size="small" :type="row.ok ? 'success' : 'danger'">
                      {{ row.ok ? '✓' : '✗' }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="detail" label="细节" show-overflow-tooltip />
                <el-table-column prop="ms" label="耗时(ms)" width="90" />
              </el-table>
            </el-collapse-item>
          </el-collapse>

          <el-divider />

          <el-input
            v-model="question"
            type="textarea"
            :rows="3"
            placeholder="例如：余弦相似度是怎么定义的？"
            :disabled="rag.loading || !courseId"
            @keydown.enter.ctrl.prevent="submit"
          />
          <div class="ask-actions">
            <span class="hint">Ctrl + Enter 发送 · 生成本机约 5~10 秒</span>
            <el-button type="primary" :loading="rag.loading" :disabled="!canAsk" @click="submit">
              提问
            </el-button>
          </div>
        </el-card>
      </el-col>

      <!-- 会话侧栏 -->
      <el-col :span="7">
        <el-card>
          <template #header>
            <strong>历史会话</strong>
            <el-tag v-if="rag.chats.length" size="small" style="margin-left: 8px">
              {{ rag.chats.length }}
            </el-tag>
          </template>

          <el-skeleton v-if="rag.chatsLoading" :rows="4" animated />
          <el-empty v-else-if="!rag.chats.length" description="还没有会话" :image-size="60" />
          <el-scrollbar v-else height="520px">
            <div
              v-for="c in rag.chats"
              :key="c.id"
              class="chat-item"
              :class="{ active: c.id === rag.chatId }"
              @click="openChat(c)"
            >
              <div class="chat-title">{{ c.title || '未命名会话' }}</div>
              <div class="chat-sub">#{{ c.id }} · {{ fmtTime(c.createdAt) }}</div>
            </div>
          </el-scrollbar>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.topbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.topbar .label {
  color: #606266;
  font-size: 14px;
}
.hint {
  color: #909399;
  font-size: 12px;
}
.messages {
  max-height: 480px;
  overflow-y: auto;
  padding-right: 4px;
}
.msg {
  margin-bottom: 14px;
}
.msg-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}
.msg-meta .time {
  color: #c0c4cc;
  font-size: 12px;
}
.bubble {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f5f7fa;
}
.msg.user .bubble {
  background: #ecf5ff;
}
.citations {
  margin-top: 8px;
  padding-left: 4px;
}
.citations-title {
  color: #606266;
  font-size: 12px;
  margin-bottom: 6px;
}
.citation {
  border-left: 3px solid #dcdfe6;
  padding: 4px 0 4px 8px;
  margin-bottom: 6px;
}
.citation-head {
  font-size: 13px;
  color: #303133;
}
.citation-head .idx {
  color: #409eff;
  margin-right: 4px;
}
.citation-head .meta {
  color: #909399;
  font-size: 12px;
  margin-left: 2px;
}
.snippet {
  color: #606266;
  font-size: 12px;
  line-height: 1.6;
  margin-top: 2px;
}
.ask-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}
.chat-item {
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid transparent;
}
.chat-item:hover {
  background: #f5f7fa;
}
.chat-item.active {
  background: #ecf5ff;
  border-color: #b3d8ff;
}
.chat-title {
  font-size: 13px;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.chat-sub {
  font-size: 12px;
  color: #c0c4cc;
  margin-top: 2px;
}
</style>
