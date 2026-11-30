import { createRouter, createWebHistory } from 'vue-router'
import { TOKEN_KEY } from '../api'

/**
 * 路由表（`ENG-007` 骨架打底，`ENG-009` 补上 MVP 一 的三个业务面）。
 *
 * ★ 路由表：
 *   `/`          骨架自查（探活 + ECharts），保留不动
 *   `/login`     认证/用户（登录 / 注册）
 *   `/courses`   课程 / 资料（含邀请码加入课程、资料导入与切片预览）
 *   `/questions` 问答·社区面（发帖 / 回复 / 采纳）
 *   `/ask`       智能问答（RAG：提问 + 引用 + 链路留痕 + 历史会话）
 *
 * ★ 路由级守卫只做"有没有令牌"这一层粗判；真正的授权在后端
 *   （`SecurityConfig` 的 `authenticated()`）—— 前端**不假装自己是安全边界**。
 * ★ 未登录跳登录页时把原路径塞进 `redirect`，登录后可原样回去。
 * ★ 这里**故意不 import App.vue**：根组件由 main.js 直接挂载，路由表若再引它就会形成
 *   循环依赖（App.vue → router → App.vue）。
 * ★ 路由懒加载（`() => import(...)`）：每条业务路由单独分包。
 */
const routes = [
  { path: '/', name: 'home', component: () => import('../views/HomeView.vue') },
  { path: '/login', name: 'login', component: () => import('../views/LoginView.vue'), meta: { public: true } },
  { path: '/courses', name: 'courses', component: () => import('../views/CoursesView.vue') },
  { path: '/questions', name: 'questions', component: () => import('../views/QuestionsView.vue') },
  { path: '/ask', name: 'ask', component: () => import('../views/AskView.vue') },
  { path: '/wrong-book', name: 'wrong-book', component: () => import('../views/WrongBookView.vue') },
  { path: '/review', name: 'review', component: () => import('../views/ReviewView.vue') },
  { path: '/stats', name: 'stats', component: () => import('../views/StatsView.vue') }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach((to) => {
  if (to.meta?.public || to.name === 'home') return true
  if (localStorage.getItem(TOKEN_KEY)) return true
  // 记住原目标（例如直接访问 /ask），登录成功后回到这里
  return { name: 'login', query: { redirect: to.fullPath } }
})

export default router
