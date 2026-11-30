import { defineStore } from 'pinia'
import api from '../api'

/**
 * 学习闭环状态桶：错题本 / 今日复习 / 学情统计 / 知识点。
 *
 * ★ 与 `course` 桶分开的原因：这三块是"学生自己的学习数据"，生命周期跟着登录用户走，
 *   登出要整体 `$reset()`，不该和课程目录混在一起。
 * ★ 契约（后端冻结）：
 *   `GET/POST /api/courses/{id}/knowledge-points`
 *   `GET/POST/PUT/DELETE /api/wrong-book`
 *   `GET /api/review/today`，`POST /api/review/{taskId}/complete|skip`
 *   `GET /api/statistics/knowledge?courseId=`
 */
export const useStudyStore = defineStore('study', {
  state: () => ({
    /** 当前选中的课程。 */
    courseId: null,
    /** 课程知识点（错题关联、统计图名称映射都要用）。 */
    knowledgePoints: [],
    /** 错题本列表。 */
    wrongBooks: [],
    /** 今日复习任务。 */
    reviewTasks: [],
    /** 学情统计：`[{ kpId, mastery }]`。 */
    statsPoints: [],
    /** 错题本筛选条件。 */
    filters: { status: null, keyword: '' },
    loadingWrongBooks: false,
    loadingReview: false,
    loadingStats: false,
    loadingKp: false
  }),
  getters: {
    /** kpId → 知识点名称（映射不到时退到 `KP#{id}`，不显示空白单元格）。 */
    kpName: (s) => (kpId) => s.knowledgePoints.find((k) => k.id === kpId)?.name || `KP#${kpId}`,
    /** 该课程是否已建知识点（错题必须关联知识点，没有就加不了）。 */
    hasKnowledgePoints: (s) => s.knowledgePoints.length > 0
  },
  actions: {
    /** 切课程：清空旧数据，并拉该课程知识点。 */
    async selectCourse(courseId) {
      if (this.courseId === courseId) return
      this.courseId = courseId
      this.wrongBooks = []
      this.reviewTasks = []
      this.statsPoints = []
      this.knowledgePoints = []
      if (courseId) {
        await this.loadKnowledgePoints(courseId)
      }
    },

    /** 拉知识点列表。 */
    async loadKnowledgePoints(courseId) {
      if (!courseId) {
        this.knowledgePoints = []
        return this.knowledgePoints
      }
      this.loadingKp = true
      try {
        const { data } = await api.get(`/courses/${courseId}/knowledge-points`)
        this.knowledgePoints = data ?? []
        return this.knowledgePoints
      } finally {
        this.loadingKp = false
      }
    },

    /**
     * 新建知识点（仅授课教师）。
     * @param {number|string} courseId 课程 id
     * @param {{name: string, parentId?: number|null, description?: string}} payload
     */
    async createKnowledgePoint(courseId, payload) {
      const { data } = await api.post(`/courses/${courseId}/knowledge-points`, payload)
      if (data?.id != null) {
        this.knowledgePoints = [...this.knowledgePoints, data]
      }
      return data
    },

    /** 拉错题列表（按当前筛选条件）。 */
    async loadWrongBooks(courseId) {
      const params = { courseId }
      if (this.filters.status !== null && this.filters.status !== '') {
        params.status = this.filters.status
      }
      if (this.filters.keyword) {
        params.keyword = this.filters.keyword
      }
      this.loadingWrongBooks = true
      try {
        const { data } = await api.get('/wrong-book', { params })
        this.wrongBooks = data ?? []
        return this.wrongBooks
      } finally {
        this.loadingWrongBooks = false
      }
    },

    /** 新增错题：成功后重新拉列表（服务端会算掌握度，前端不自己编）。 */
    async addWrongBook(payload) {
      const { data } = await api.post('/wrong-book', payload)
      await this.loadWrongBooks(payload?.courseId ?? this.courseId)
      return data
    },

    /** 更新错题（只传要改的字段）。 */
    async updateWrongBook(id, payload) {
      const { data } = await api.put(`/wrong-book/${id}`, payload)
      await this.loadWrongBooks(this.courseId)
      return data
    },

    /** 归档错题（后端会一并关闭未完成的复习任务）。 */
    async archiveWrongBook(id) {
      const { data } = await api.delete(`/wrong-book/${id}`)
      this.wrongBooks = this.wrongBooks.filter((w) => w.id !== id)
      return data
    },

    /** 今日复习（只读，服务端不生成新任务）。 */
    async loadReview() {
      this.loadingReview = true
      try {
        const { data } = await api.get('/review/today')
        this.reviewTasks = data ?? []
        return this.reviewTasks
      } finally {
        this.loadingReview = false
      }
    },

    /**
     * 提交复习结果。
     * @param {number|string} taskId 复习任务 id
     * @param {0|1|2} result 0 仍不会（重置周期）/ 1 模糊 / 2 已掌握
     */
    async completeReview(taskId, result) {
      const { data } = await api.post(`/review/${taskId}/complete`, { result })
      this.reviewTasks = this.reviewTasks.filter((t) => t.id !== taskId)
      return data
    },

    /** 跳过本次复习（不重置周期）。 */
    async skipReview(taskId) {
      const { data } = await api.post(`/review/${taskId}/skip`)
      this.reviewTasks = this.reviewTasks.filter((t) => t.id !== taskId)
      return data
    },

    /** 学情统计：知识点掌握度。 */
    async loadStats(courseId) {
      if (!courseId) {
        this.statsPoints = []
        return []
      }
      this.loadingStats = true
      try {
        const { data } = await api.get('/statistics/knowledge', { params: { courseId } })
        this.statsPoints = data?.points ?? []
        return this.statsPoints
      } finally {
        this.loadingStats = false
      }
    }
  }
})
