<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { useAppStore } from './stores/app'
import { useCourseStore } from './stores/course'
import { useRagStore } from './stores/rag'
import { useStudyStore } from './stores/study'

/**
 * 应用根组件。
 *
 * ★ 四件事：① 顶栏（产品名 + 登录态 + 登出）；② 导航到七个业务面；
 *   ③ 启动时恢复登录态（`fetchMe`）；④ 顶层 `ElConfigProvider` 注入中文语言包。
 * ★ 语言包走 `ElConfigProvider` 而不是 `app.use(ElementPlus, {locale})`：
 *   前者能与 **Element Plus 按需引入**共存，后者会把整包组件拉进来（主包 1MB+）。
 * ★ 登出时把 `course` / `rag` / `study` 三个桶一起 reset —— 令牌已吊销，旧数据不该留在内存里。
 */
const app = useAppStore()
const courseStore = useCourseStore()
const ragStore = useRagStore()
const studyStore = useStudyStore()
const router = useRouter()
const backend = ref('未探测')

onMounted(async () => {
  backend.value = await app.probeBackend()
  await app.fetchMe()
})

async function doLogout() {
  await app.logout()
  courseStore.$reset()
  ragStore.$reset()
  studyStore.$reset()
  router.push('/login')
}
</script>

<template>
  <el-config-provider :locale="zhCn">
    <el-container style="min-height: 100vh">
      <el-header style="display: flex; align-items: center; gap: 12px">
        <strong>智课伴</strong>
        <el-tag type="info" size="small">RAG · 课程问答</el-tag>
        <el-tag size="small">后端探活：{{ backend }}</el-tag>

        <el-menu
          mode="horizontal"
          :ellipsis="false"
          style="flex: 1; border-bottom: none"
          router
          :default-active="$route.path"
        >
          <el-menu-item index="/ask">智能问答</el-menu-item>
          <el-menu-item index="/courses">课程 / 资料</el-menu-item>
          <el-menu-item index="/questions">问答社区</el-menu-item>
          <el-menu-item index="/wrong-book">错题本</el-menu-item>
          <el-menu-item index="/review">今日复习</el-menu-item>
          <el-menu-item index="/stats">学情统计</el-menu-item>
          <el-menu-item index="/">骨架自查</el-menu-item>
        </el-menu>

        <el-tag v-if="app.loggedIn" type="success" size="small">{{ app.displayName }}</el-tag>
        <el-button v-if="app.loggedIn" size="small" @click="doLogout">登出</el-button>
        <el-button v-else size="small" type="primary" @click="$router.push('/login')">登录</el-button>
      </el-header>

      <el-main>
        <router-view />
      </el-main>
    </el-container>
  </el-config-provider>
</template>
