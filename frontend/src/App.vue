<script setup>
import { ref, onMounted } from 'vue'
import { useAppStore } from './stores/app'
import HealthChart from './components/HealthChart.vue'

/**
 * 应用根组件骨架（ENG-007 任务①，可空实现）。
 * ★ 只做两件事：① 打后端探活端点（证明前后端骨架能对接）；② 挂一个 ECharts 空图。
 */
const store = useAppStore()
const backend = ref('未探测')

onMounted(async () => {
  backend.value = await store.probeBackend()
})
</script>

<template>
  <el-container style="min-height: 100vh">
    <el-header style="display: flex; align-items: center; gap: 12px">
      <strong>智课伴毕设</strong>
      <el-tag type="info" size="small">仓骨架（ENG-007）</el-tag>
      <el-tag size="small">后端探活：{{ backend }}</el-tag>
    </el-header>
    <el-main>
      <el-card>
        <template #header>ECharts 就位检查</template>
        <HealthChart />
      </el-card>
    </el-main>
  </el-container>
</template>
