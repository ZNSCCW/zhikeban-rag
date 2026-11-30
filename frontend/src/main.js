import { createApp } from 'vue'
import { createPinia } from 'pinia'

// ★ 函数式 API 的样式不会被 `unplugin-vue-components` 自动插入（它只管模板里的组件），
//   这里显式引两条，避免 ElMessage 弹出来是"没有样式的裸文字"。
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'

import App from './App.vue'
import router from './router'

/**
 * 前端入口。
 *
 * ★ **Element Plus 不再全量注册**：组件与 `ElMessage` 由 `unplugin-vue-components` /
 *   `unplugin-auto-import` 按需注入（配置见 `vite.config.js`），样式也随组件按需插入。
 *   语言包由根组件 `App.vue` 的 `ElConfigProvider` 提供 —— 这是与按需模式兼容的做法，
 *   `app.use(ElementPlus, { locale })` 会把整包组件拉进主包。
 * ★ ECharts 在 `src/utils/echarts.js` 里按需注册（只含 Bar / Line / Grid / Tooltip / Canvas）。
 */
const app = createApp(App)

app.use(createPinia())
app.use(router)

app.mount('#app')
