import { defineStore } from 'pinia'
import api from '../api'

/**
 * 业务数据桶（课程 / 资料 / 问答社区面 / 资料导入）。
 *
 * ★ 全部走 `/api`（见 `src/api/index.js`，自动带 Bearer 令牌）。
 * ★ 问答会话状态**不在这里**：见 `src/stores/rag.js`（`/ask` 页专用）。
 * ★ 本桶负责的导入相关契约（后端冻结）：
 *   `POST /api/courses/join`            `{inviteCode}` → `{courseId, name, role, joined}`
 *   `POST /api/materials/{id}/ingest`   `{text, chapter}` → `{materialId, chunks, embedded, dim, charCount, parseStatus}`
 *   `GET  /api/materials/{id}/chunks`   → `{materialId, count, chunks:[{id, chunkIndex, chapter, pageNo, preview}]}`
 */
/**
 * 资料导入的单独超时：一篇长文要切片后**逐片调嵌入**，几十片就必然超过 axios 默认 10s。
 * 只在 `ingestMaterial` 覆盖，不动全局实例。
 */
export const INGEST_TIMEOUT = 120000

export const useCourseStore = defineStore('course', {
  state: () => ({
    courses: [],
    materials: [],
    questions: [],
    /** 当前帖子的回复。 */
    answers: [],
    /**
     * materialId → 切片数。
     * ★ 首选后端 `GET /api/materials` 返回的 `chunkCount`；`ingest` / `chunks`
     *   的返回值再校准一次，避免导入后要等刷新才更新。
     */
    chunkCounts: {},
    loading: false
  }),
  actions: {
    async loadCourses() {
      const { data } = await api.get('/courses')
      this.courses = data ?? []
      return this.courses
    },

    async createCourse(payload) {
      const { data } = await api.post('/courses', payload)
      this.courses = [data, ...this.courses]
      return data
    },

    /**
     * 凭邀请码加入课程。
     * @param {string} inviteCode 邀请码
     * @returns {Promise<object>} `{courseId, name, role, joined}`
     */
    async joinCourse(inviteCode) {
      const { data } = await api.post('/courses/join', { inviteCode })
      return data
    },

    async loadMaterials(courseId) {
      const { data } = await api.get('/materials', { params: courseId ? { courseId } : {} })
      this.materials = data ?? []
      // ★ 列表已带 chunkCount（后端批量算好），直接回填；缺字段的保持"未知"
      for (const m of this.materials) {
        if (typeof m?.chunkCount === 'number') {
          this.chunkCounts[m.id] = m.chunkCount
        }
      }
      return this.materials
    },

    async createMaterial(payload) {
      const { data } = await api.post('/materials', payload)
      this.materials = [data, ...this.materials]
      return data
    },

    /**
     * 导入纯文本：后端负责切片 + 嵌入，返回本资料的切片数。
     * ★ 导入后立刻把 `chunks` 写进 `chunkCounts`，表格里的「切片数」随之刷新。
     * @param {number|string} materialId 资料 id
     * @param {{text: string, chapter?: string}} payload 正文与章节
     */
    async ingestMaterial(materialId, payload) {
      const { data } = await api.post(`/materials/${materialId}/ingest`, payload, {
        timeout: INGEST_TIMEOUT
      })
      if (data && typeof data.chunks === 'number') {
        this.chunkCounts[materialId] = data.chunks
      }
      return data
    },

    /**
     * 查看某资料的切片（只取前 80 字的预览）。
     * ★ 顺手用响应里的 `count` 校准「切片数」列。
     * @param {number|string} materialId 资料 id
     */
    async loadChunks(materialId) {
      const { data } = await api.get(`/materials/${materialId}/chunks`)
      if (data && typeof data.count === 'number') {
        this.chunkCounts[materialId] = data.count
      }
      return data
    },

    async loadQuestions(courseId) {
      const { data } = await api.get('/questions', { params: courseId ? { courseId } : {} })
      this.questions = data ?? []
      return this.questions
    },

    async createQuestion(payload) {
      const { data } = await api.post('/questions', payload)
      this.questions = [data, ...this.questions]
      return data
    },

    async loadAnswers(questionId) {
      const { data } = await api.get(`/questions/${questionId}/answers`)
      this.answers = data ?? []
      return this.answers
    },

    async reply(questionId, payload) {
      const { data } = await api.post(`/questions/${questionId}/answers`, payload)
      this.answers = [...this.answers, data]
      return data
    },

    async accept(questionId, answerId) {
      const { data } = await api.post(`/questions/${questionId}/accept`, { answerId })
      return data
    }
  }
})
