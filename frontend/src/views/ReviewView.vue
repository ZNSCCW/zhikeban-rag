<script setup>
import { onMounted, ref } from 'vue'
import { useStudyStore } from '../stores/study'
import { errText } from '../api'

/**
 * 今日复习页（`/review`）。
 *
 * ★ 复习结果是三档而不是"对/错"：仍不会(0) / 模糊(1) / 已掌握(2)。
 *   其中 **0 会重置该题的复习周期**（后端按今天重排 1/2/4/7/15/30 天），所以点它要二次确认。
 * ★ 完成与跳过都是**条件更新**：重复提交后端返回 409，这里如实提示，不假装成功。
 */

const study = useStudyStore()
const busy = ref(false)
/** 正在提交的任务 id（逐行 loading，避免整表锁死）。 */
const submittingId = ref(null)

const RESULT_TEXT = { 0: '仍不会', 1: '模糊', 2: '已掌握' }

/** `2026-11-30` → `11-30`（复习列表只关心日期，年份占地方）。 */
function shortDate(value) {
  if (!value) return '—'
  return String(value).slice(5, 10)
}

async function refresh() {
  busy.value = true
  try {
    await study.loadReview()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    busy.value = false
  }
}

/** 提交复习结果；`result === 0` 会重置周期，先确认。 */
async function complete(task, result) {
  if (result === 0) {
    try {
      await ElMessageBox.confirm(
        '标记「仍不会」会关闭该题当前未完成的复习任务，并从今天起重新排一轮（1/2/4/7/15/30 天）。继续？',
        '重置复习周期',
        { type: 'warning', confirmButtonText: '仍不会，重排', cancelButtonText: '取消' }
      )
    } catch {
      return
    }
  }
  submittingId.value = task.id
  try {
    await study.completeReview(task.id, result)
    ElMessage.success(`已记录：${RESULT_TEXT[result]}`)
  } catch (e) {
    if (e?.response?.status === 409) {
      // 409 = 别的标签页/上一次请求已经处理过这条任务
      ElMessage.warning('该任务已完成或已跳过，不能重复提交')
      await refresh()
    } else {
      ElMessage.error(errText(e))
    }
  } finally {
    submittingId.value = null
  }
}

async function skip(task) {
  submittingId.value = task.id
  try {
    await study.skipReview(task.id)
    ElMessage.success('已跳过（复习周期不变）')
  } catch (e) {
    if (e?.response?.status === 409) {
      ElMessage.warning('该任务已完成或已跳过，不能重复提交')
      await refresh()
    } else {
      ElMessage.error(errText(e))
    }
  } finally {
    submittingId.value = null
  }
}

onMounted(refresh)
</script>

<template>
  <el-card>
    <template #header>
      <strong>今日复习</strong>
      <el-tag type="info" size="small" style="margin-left: 8px">
        到期 {{ study.reviewTasks.length }} 项
      </el-tag>
      <el-button size="small" style="float: right" :loading="busy" @click="refresh">刷新</el-button>
    </template>

    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom: 12px"
      title="按艾宾浩斯节点（1/2/4/7/15/30 天）排期；这里只读到期的未完成任务，不会自动生成新任务。"
    />

    <el-table v-loading="busy" :data="study.reviewTasks" height="440" border>
      <el-table-column label="计划日期" width="110">
        <template #default="{ row }">{{ shortDate(row.planDate) }}</template>
      </el-table-column>
      <el-table-column label="节点" width="90">
        <template #default="{ row }">第 {{ row.stage }} 天</template>
      </el-table-column>
      <el-table-column prop="wrongId" label="错题 ID" width="100" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 0 ? 'warning' : 'info'" size="small">
            {{ row.status === 0 ? '待复习' : '已处理' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="280">
        <template #default="{ row }">
          <el-button
            size="small"
            type="danger"
            plain
            :loading="submittingId === row.id"
            @click="complete(row, 0)"
          >仍不会</el-button>
          <el-button
            size="small"
            type="warning"
            plain
            :loading="submittingId === row.id"
            @click="complete(row, 1)"
          >模糊</el-button>
          <el-button
            size="small"
            type="success"
            plain
            :loading="submittingId === row.id"
            @click="complete(row, 2)"
          >已掌握</el-button>
          <el-button
            size="small"
            text
            :loading="submittingId === row.id"
            @click="skip(row)"
          >跳过</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="今天没有到期的复习任务" :image-size="90" />
      </template>
    </el-table>
  </el-card>
</template>
