import { defineStore } from 'pinia'
import api from '../api'

/**
 * 智能问答状态桶（`/ask` 页专用，与 `course` 桶分开）。
 *
 * ★ 只放"问答会话"相关的状态：当前课程、会话列表、当前会话的消息、最近一次回答的
 *   引用 / 降级 / 链路留痕。课程与资料仍归 `useCourseStore()`。
 * ★ 契约口径（后端冻结）：
 *   `POST /api/rag/ask` → `{chatId, messageId, content, citations[], degraded, degradeReason, traces[]}`
 *   `GET  /api/rag/chats?courseId=` → `[{id, courseId, title, createdAt}]`
 *   `GET  /api/rag/chats/{id}` → `{id, courseId, title, messages[]}`
 *   引用卡片字段：`materialId / materialName / chapter / pageNo / snippet / modelCited`。
 */

/**
 * 问答请求的单独超时：生成 5~10 秒，axios 实例默认 10s 会误超时。
 * 只在 `ask` 这一处覆盖，不动全局实例。
 */
export const ASK_TIMEOUT = 180000

export const useRagStore = defineStore('rag', {
  state: () => ({
    /** 当前选中的课程。 */
    courseId: null,
    /** 当前课程的历史会话列表。 */
    chats: [],
    /** 当前会话 id（新会话为 null，首次提问后由响应回填）。 */
    chatId: null,
    /** 当前会话的消息（user / assistant 交替，assistant 带 citations）。 */
    messages: [],
    /** 最近一次 `ask` 的完整响应（traces / degraded 只对最新一轮有效）。 */
    answer: null,
    /** 提问进行中（生成阶段）。 */
    loading: false,
    /** 拉会话列表进行中。 */
    chatsLoading: false,
    /** 拉单个会话进行中。 */
    chatLoading: false
  }),
  getters: {
    /** 最近一次回答的链路留痕。 */
    traces: (s) => s.answer?.traces ?? [],
    /** 是否走了降级（只有明确 `true` 才算，避免把 `null` 当降级）。 */
    degraded: (s) => s.answer?.degraded === true,
    /** 降级原因（后端没给就退到一句兜底说明，不显示 "null"）。 */
    degradeReason: (s) => s.answer?.degradeReason || '模型不可用，已改用检索片段直出',
    /** 当前会话是否已有消息（决定空状态与输入区提示）。 */
    inConversation: (s) => s.messages.length > 0
  },
  actions: {
    /** 切换课程：换了课就清掉旧会话与旧消息（不同课程的历史不能混）。 */
    selectCourse(courseId) {
      if (this.courseId === courseId) {
        return
      }
      this.courseId = courseId
      this.chats = []
      this.newConversation()
    },

    /** 开一个新会话（清空当前上下文，下一次提问不带 chatId）。 */
    newConversation() {
      this.chatId = null
      this.messages = []
      this.answer = null
    },

    /**
     * 拉当前课程的历史会话。
     * @returns {Promise<Array>} 会话列表（无课程时返回空数组，不发请求）
     */
    async loadChats() {
      if (!this.courseId) {
        this.chats = []
        return this.chats
      }
      this.chatsLoading = true
      try {
        const { data } = await api.get('/rag/chats', { params: { courseId: this.courseId } })
        this.chats = data ?? []
        return this.chats
      } finally {
        this.chatsLoading = false
      }
    },

    /**
     * 打开一个历史会话并回显消息。
     * ★ 历史消息不带 traces / degraded（契约里没有），故 `answer` 置空，
     *   页面上的「链路留痕」与降级提示只在刚问完的那一轮出现。
     * @param {number|string} id 会话 id
     */
    async loadChat(id) {
      this.chatLoading = true
      try {
        const { data } = await api.get(`/rag/chats/${id}`)
        this.chatId = data?.id ?? id
        this.messages = data?.messages ?? []
        this.answer = null
        return data
      } finally {
        this.chatLoading = false
      }
    },

    /**
     * 提问：`POST /api/rag/ask`（单独放宽 timeout）。
     *
     * ★ 先把用户消息乐观插入，请求失败再撤回 —— 避免"问了一句却没有任何回复"的假会话。
     * ★ 成功后把 `chatId` 记下来，下一轮提问带上它即可继续同一会话。
     * @param {string} question 问题原文
     * @returns {Promise<object>} 后端响应
     */
    async ask(question) {
      const q = (question ?? '').trim()
      if (!q || !this.courseId) {
        return null
      }
      const localId = `local-${Date.now()}`
      this.messages.push({
        id: localId,
        role: 'user',
        content: q,
        citations: null,
        createdAt: new Date().toISOString()
      })
      this.loading = true
      this.answer = null
      try {
        const { data } = await api.post(
          '/rag/ask',
          { courseId: this.courseId, question: q, chatId: this.chatId },
          { timeout: ASK_TIMEOUT }
        )
        this.chatId = data?.chatId ?? this.chatId
        this.answer = data ?? null
        this.messages.push({
          id: data?.messageId ?? `local-a-${Date.now()}`,
          role: 'assistant',
          content: data?.content ?? '',
          citations: data?.citations ?? [],
          createdAt: new Date().toISOString()
        })
        // 新会话要出现在侧栏里；列表刷新失败不影响本轮回答
        this.loadChats().catch(() => {})
        return data
      } catch (e) {
        // 撤回乐观插入的那条（失败的那一轮不留半截会话）
        this.messages = this.messages.filter((m) => m.id !== localId)
        throw e
      } finally {
        this.loading = false
      }
    }
  }
})
