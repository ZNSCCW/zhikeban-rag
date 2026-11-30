import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

/**
 * Vite 构建配置。
 *
 * ★ Element Plus **按需引入**：模板里的 `el-*` 组件由 `unplugin-vue-components` 自动注册，
 *   `ElMessage` / `ElMessageBox` 这类函数式 API 由 `unplugin-auto-import` 自动注入，
 *   样式随组件一起按需插入（`importStyle: 'css'`）。
 *   ⇒ 不再 `app.use(ElementPlus)`、不再引 `element-plus/dist/index.css`（那是 360KB 的全量样式）。
 * ★ 语言包走 `App.vue` 的 `ElConfigProvider`，与按需模式兼容。
 * ★ 手动分包：Vue 运行时 / Element Plus / ECharts 各成一个 vendor chunk，
 *   业务代码改动时这三个大包的内容哈希不变，利于缓存。
 */
export default defineConfig({
  plugins: [
    vue(),
    AutoImport({
      // ★ 函数式 API 直接指向**具体组件模块**：从 `element-plus/es` 那个 barrel 里取
      //   `ElMessage` 会把大量没用到的组件一起带进来（实测 vendor-element 会多出 ~300KB）。
      imports: [
        { 'element-plus/es/components/message/index': ['ElMessage'] },
        { 'element-plus/es/components/message-box/index': ['ElMessageBox'] }
      ],
      dts: false
    }),
    Components({
      resolvers: [ElementPlusResolver({ importStyle: 'css' })],
      dts: false
    })
  ],
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) return undefined
          if (id.includes('echarts') || id.includes('zrender')) return 'vendor-echarts'
          if (id.includes('element-plus')) return 'vendor-element'
          if (
            id.includes('/vue/') ||
            id.includes('@vue/') ||
            id.includes('vue-router') ||
            id.includes('pinia')
          ) {
            return 'vendor-vue'
          }
          return 'vendor'
        }
      }
    }
  },
  server: {
    host: '0.0.0.0',
    port: 5173,
    proxy: {
      '/api': {
        target: process.env.VITE_API_TARGET || 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
