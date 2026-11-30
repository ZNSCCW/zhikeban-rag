<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import echarts from '../utils/echarts'
import { useCourseStore } from '../stores/course'
import { useStudyStore } from '../stores/study'
import { errText } from '../api'

/**
 * 学情统计页（`/stats`）。
 *
 * ★ 数据只有一个：每个知识点的掌握度（0~100，后端按难度/耗时/时间衰减算出）。
 *   这里用横向柱状图展示，`kpId` 通过知识点列表映射成可读名称，映射不到时显示 `KP#{id}`。
 * ★ 空数据不画空图，直接给空状态——空图会被误读成"掌握度都是 0"。
 */

const courseStore = useCourseStore()
const study = useStudyStore()

const courseId = ref(null)
const el = ref(null)
const busy = ref(false)
let chart = null

const hasData = computed(() => study.statsPoints.length > 0)

/** 平均掌握度（给一句人读的概况，避免只看图）。 */
const avgMastery = computed(() => {
  if (!study.statsPoints.length) return '—'
  const sum = study.statsPoints.reduce((acc, p) => acc + Number(p.mastery ?? 0), 0)
  return (sum / study.statsPoints.length).toFixed(1)
})

function render() {
  if (!el.value) return
  if (!chart) {
    chart = echarts.init(el.value)
  }
  // 按掌握度升序，横向柱状图从下往上画 ⇒ 最高的落在最上面
  const rows = [...study.statsPoints]
    .map((p) => ({ name: study.kpName(p.kpId), value: Number(p.mastery ?? 0) }))
    .sort((a, b) => a.value - b.value)

  chart.setOption(
    {
      tooltip: {
        trigger: 'axis',
        axisPointer: { type: 'shadow' },
        formatter: (params) => {
          const p = Array.isArray(params) ? params[0] : params
          return `${p.name}<br/>掌握度：<b>${p.value}</b>`
        }
      },
      grid: { left: 140, right: 60, top: 16, bottom: 28 },
      xAxis: { type: 'value', min: 0, max: 100, name: '掌握度' },
      yAxis: {
        type: 'category',
        data: rows.map((r) => r.name),
        axisLabel: { width: 120, overflow: 'truncate' }
      },
      series: [
        {
          type: 'bar',
          data: rows.map((r) => r.value),
          barMaxWidth: 22,
          itemStyle: {
            color: '#409eff',
            borderRadius: [0, 4, 4, 0]
          },
          label: { show: true, position: 'right', formatter: '{c}' }
        }
      ]
    },
    true
  )
  chart.resize()
}

async function load(id) {
  busy.value = true
  try {
    // 知识点由 `selectCourse` 负责；这里只刷统计，避免切课程时重复拉两遍知识点
    await study.loadStats(id)
    await nextTick()
    if (hasData.value) {
      render()
    }
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    busy.value = false
  }
}

async function switchCourse(id) {
  await study.selectCourse(id)
  await load(id)
}

function onResize() {
  chart?.resize()
}

watch(
  () => study.statsPoints.length,
  async () => {
    await nextTick()
    if (hasData.value) render()
  }
)

onMounted(async () => {
  window.addEventListener('resize', onResize)
  try {
    await courseStore.loadCourses()
  } catch (e) {
    ElMessage.error(errText(e))
    return
  }
  if (!courseStore.courses.length) return
  courseId.value = courseStore.courses[0].id
  await switchCourse(courseId.value)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  chart?.dispose()
  chart = null
})
</script>

<template>
  <el-card v-loading="busy">
    <template #header>
      <strong>学情统计</strong>
      <el-tag type="info" size="small" style="margin-left: 8px">知识点掌握度</el-tag>
      <el-tag v-if="hasData" type="success" size="small" style="margin-left: 8px">
        平均 {{ avgMastery }}
      </el-tag>
    </template>

    <div style="margin-bottom: 12px">
      <el-select v-model="courseId" placeholder="选择课程" style="width: 220px" @change="switchCourse">
        <el-option v-for="c in courseStore.courses" :key="c.id" :label="c.name" :value="c.id" />
      </el-select>
      <el-button style="margin-left: 8px" @click="load(courseId)">刷新</el-button>
    </div>

    <div v-show="hasData" ref="el" style="width: 100%; height: 420px"></div>
    <el-empty
      v-if="!hasData && !busy"
      description="还没有掌握度数据：先录入错题并完成复习，这里才会出图"
      :image-size="90"
    />
  </el-card>
</template>
