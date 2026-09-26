import { defineStore } from 'pinia'
import axios from 'axios'

/**
 * 应用级状态桶骨架（ENG-007 任务①）。
 *
 * ★ 本文件是 **Pinia 真实引用**的落点（`defineStore`）—— 与 `main.js` 的 `createPinia()`
 *   一起构成"状态管理四层栈就位"的证据。
 * ★ 只放一个探活动作；业务 store（用户 / 课程 / 问答 …）属后续编码单。
 */
export const useAppStore = defineStore('app', {
  state: () => ({
    backendStatus: '未探测',
    loading: false
  }),
  actions: {
    /** 打后端骨架的探活端点（backend/src/main/java/.../controller/HealthController.java）。 */
    async probeBackend() {
      this.loading = true
      try {
        const { data } = await axios.get('/api/health', { timeout: 3000 })
        this.backendStatus = data?.status === 'UP' ? 'UP' : `未知（${JSON.stringify(data)}）`
      } catch (e) {
        // ★ 骨架单：后端没起不算错误，如实记下即可（前端可离线单独起）
        this.backendStatus = `不可达（${e?.code || e?.message || 'unknown'}）`
      } finally {
        this.loading = false
      }
      return this.backendStatus
    }
  }
})
