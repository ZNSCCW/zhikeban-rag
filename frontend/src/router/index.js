import { createRouter, createWebHistory } from 'vue-router'
import { h } from 'vue'

/**
 * 路由骨架（ENG-007 任务①，可空实现）。
 *
 * ★ 只有一条占位路由；业务路由（问答社区 / AI 助教 / 错题本 / 管理后台 …）属后续编码单。
 * ★ 这里**故意不 import App.vue**：根组件由 main.js 直接挂载，路由表若再引它就会形成
 *   循环依赖（App.vue → router → App.vue）。占位路由用内联渲染函数。
 */
const Placeholder = {
  name: 'HomePlaceholder',
  render: () => h('div', { style: 'padding:8px 0' }, '路由骨架已就位（ENG-007 可空实现）')
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'home', component: Placeholder }
  ]
})

export default router
