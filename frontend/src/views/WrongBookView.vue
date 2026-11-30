<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useCourseStore } from '../stores/course'
import { useStudyStore } from '../stores/study'
import { errText } from '../api'

/**
 * 错题本页（`/wrong-book`）。
 *
 * ★ 三件事：① 按课程 / 状态 / 关键词筛错题；② 手动新增与编辑；③ 归档（同时关闭未完成复习任务）。
 * ★ 错题**必须关联 1~3 个知识点**（后端强制），所以知识点为空时先引导建知识点；
 *   新建知识点只有授课教师有权限，403 时如实提示，不在前端假装成功。
 */

const courseStore = useCourseStore()
const study = useStudyStore()

/** 掌握等级：0 未掌握 / 1 模糊 / 2 基本掌握 / 3 已掌握（与后端 `mastery_level` 同口径）。 */
const LEVEL_TEXT = ['未掌握', '模糊', '基本掌握', '已掌握']
const LEVEL_TAG = ['danger', 'warning', 'primary', 'success']

/** 错题状态：0 待复习 / 1 已掌握 / 2 已归档。 */
const STATUS_TEXT = { 0: '待复习', 1: '已掌握', 2: '已归档' }
const STATUS_TAG = { 0: 'warning', 1: 'success', 2: 'info' }

const courseId = ref(null)
const busy = ref(false)

const dialog = reactive({ visible: false, mode: 'add', id: null, loading: false })
const form = reactive({
  questionContent: '',
  myAnswer: '',
  rightAnswer: '',
  errorReason: '',
  masteryMark: '未掌握',
  kpIds: []
})

const kpDialog = reactive({ visible: false, loading: false })
const kpForm = reactive({ name: '', parentId: null, description: '' })

const isEdit = computed(() => dialog.mode === 'edit')

/** 等级 → 文案 / 标签色（越界时给个安全值，不在表格里显示 undefined）。 */
function levelText(level) {
  return LEVEL_TEXT[level] ?? '未知'
}
function levelTag(level) {
  return LEVEL_TAG[level] ?? 'info'
}

/** 分数展示：后端是 DECIMAL(5,2)，这里固定一位小数，避免 42.35/42.3500001 两种样子。 */
function scoreText(score) {
  return typeof score === 'number' ? score.toFixed(1) : '—'
}

/** 时间展示：`2026-11-30T15:20:00` → `2026-11-30 15:20`。 */
function fmtTime(value) {
  if (!value) return '—'
  return String(value).slice(0, 16).replace('T', ' ')
}

async function refresh() {
  if (!courseId.value) return
  busy.value = true
  try {
    await study.loadWrongBooks(courseId.value)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    busy.value = false
  }
}

async function switchCourse(id) {
  try {
    await study.selectCourse(id)
    await refresh()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

function resetForm() {
  form.questionContent = ''
  form.myAnswer = ''
  form.rightAnswer = ''
  form.errorReason = ''
  form.masteryMark = '未掌握'
  form.kpIds = []
}

function openAdd() {
  dialog.mode = 'add'
  dialog.id = null
  resetForm()
  dialog.visible = true
}

/** 编辑：只回填后端给的字段；`kpIds` 列表接口不返回，留空 = 不修改知识点。 */
function openEdit(row) {
  dialog.mode = 'edit'
  dialog.id = row.id
  form.questionContent = row.questionContent ?? ''
  form.myAnswer = row.myAnswer ?? ''
  form.rightAnswer = row.rightAnswer ?? ''
  form.errorReason = row.errorReason ?? ''
  form.masteryMark = markOf(row.masteryScore)
  form.kpIds = []
  dialog.visible = true
}

/** 分值 → 手动掌握标记（PUT 只认这三个词）。 */
function markOf(score) {
  const n = typeof score === 'number' ? score : 0
  if (n >= 70) return '已掌握'
  if (n >= 40) return '模糊'
  return '未掌握'
}

async function submitForm() {
  if (!courseId.value) return ElMessage.warning('请先选择课程')
  if (!form.questionContent.trim()) return ElMessage.warning('题目内容不能为空')
  if (!isEdit.value) {
    if (form.kpIds.length === 0) return ElMessage.warning('至少关联 1 个知识点')
    if (form.kpIds.length > 3) return ElMessage.warning('最多关联 3 个知识点')
  }

  dialog.loading = true
  try {
    if (isEdit.value) {
      const payload = { errorReason: form.errorReason, masteryMark: form.masteryMark }
      // ★ 编辑时知识点留空表示"不改"，不要把空数组发上去清空关联
      if (form.kpIds.length > 0) payload.kpIds = form.kpIds
      await study.updateWrongBook(dialog.id, payload)
      ElMessage.success('已更新')
    } else {
      await study.addWrongBook({
        courseId: courseId.value,
        questionContent: form.questionContent.trim(),
        myAnswer: form.myAnswer || null,
        rightAnswer: form.rightAnswer || null,
        errorReason: form.errorReason || null,
        masteryMark: form.masteryMark,
        kpIds: form.kpIds
      })
      ElMessage.success('已加入错题本')
    }
    dialog.visible = false
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    dialog.loading = false
  }
}

async function archive(row) {
  try {
    await ElMessageBox.confirm(
      `归档后该题不再出现在列表里，未完成的复习任务也会一并关闭。确定归档「${row.questionContent}」？`,
      '归档错题',
      { type: 'warning', confirmButtonText: '归档', cancelButtonText: '取消' }
    )
  } catch {
    return // 用户取消
  }
  try {
    await study.archiveWrongBook(row.id)
    ElMessage.success('已归档')
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function createKp() {
  if (!courseId.value) return
  if (!kpForm.name.trim()) return ElMessage.warning('知识点名称不能为空')
  kpDialog.loading = true
  try {
    await study.createKnowledgePoint(courseId.value, {
      name: kpForm.name.trim(),
      parentId: kpForm.parentId || null,
      description: kpForm.description || null
    })
    kpForm.name = ''
    kpForm.description = ''
    kpDialog.visible = false
    ElMessage.success('知识点已创建')
  } catch (e) {
    if (e?.response?.status === 403) {
      ElMessage.error('只有授课教师可以创建知识点')
    } else {
      ElMessage.error(errText(e))
    }
  } finally {
    kpDialog.loading = false
  }
}

onMounted(async () => {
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
</script>

<template>
  <el-card>
    <template #header>
      <strong>错题本</strong>
      <el-tag type="info" size="small" style="margin-left: 8px">错题 · 复习 · 掌握度</el-tag>
      <el-button type="primary" size="small" style="float: right" @click="openAdd">录入错题</el-button>
    </template>

    <div style="display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px">
      <el-select v-model="courseId" placeholder="选择课程" style="width: 200px" @change="switchCourse">
        <el-option v-for="c in courseStore.courses" :key="c.id" :label="c.name" :value="c.id" />
      </el-select>
      <el-select v-model="study.filters.status" placeholder="状态" clearable style="width: 140px" @change="refresh">
        <el-option label="待复习" :value="0" />
        <el-option label="已掌握" :value="1" />
        <el-option label="已归档" :value="2" />
      </el-select>
      <el-input
        v-model="study.filters.keyword"
        placeholder="按题目内容搜索"
        clearable
        style="width: 220px"
        @keyup.enter="refresh"
        @clear="refresh"
      />
      <el-button :loading="busy" @click="refresh">查询</el-button>
    </div>

    <el-alert
      v-if="!study.loadingKp && !study.hasKnowledgePoints"
      type="warning"
      :closable="false"
      style="margin-bottom: 12px"
      title="该课程还没有知识点，暂时无法录入错题"
      description="错题必须关联 1~3 个知识点。请先由授课教师创建知识点（下方按钮）。"
    >
      <template #default>
        <el-button size="small" type="primary" @click="kpDialog.visible = true">新建知识点</el-button>
      </template>
    </el-alert>

    <el-table v-loading="busy" :data="study.wrongBooks" height="420" border>
      <el-table-column prop="questionContent" label="题目" min-width="220" show-overflow-tooltip />
      <el-table-column prop="myAnswer" label="我的答案" width="120" show-overflow-tooltip />
      <el-table-column prop="rightAnswer" label="正确答案" width="120" show-overflow-tooltip />
      <el-table-column prop="errorReason" label="错误原因" width="140" show-overflow-tooltip />
      <el-table-column label="掌握度" width="130">
        <template #default="{ row }">
          <el-tag :type="levelTag(row.masteryLevel)" size="small">{{ levelText(row.masteryLevel) }}</el-tag>
          <span style="margin-left: 6px; color: #909399">{{ scoreText(row.masteryScore) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="STATUS_TAG[row.status] ?? 'info'" size="small">
            {{ STATUS_TEXT[row.status] ?? '未知' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="录入时间" width="140">
        <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button size="small" text type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" text type="danger" @click="archive(row)">归档</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="这门课还没有错题，点右上角「录入错题」" :image-size="80" />
      </template>
    </el-table>
  </el-card>

  <!-- 新增 / 编辑错题 -->
  <el-dialog v-model="dialog.visible" :title="isEdit ? '编辑错题' : '录入错题'" width="560px">
    <el-form label-width="90px">
      <el-form-item label="题目" required>
        <el-input v-model="form.questionContent" type="textarea" :rows="3" :disabled="isEdit" placeholder="题干原文" />
      </el-form-item>
      <el-form-item label="我的答案">
        <el-input v-model="form.myAnswer" :disabled="isEdit" />
      </el-form-item>
      <el-form-item label="正确答案">
        <el-input v-model="form.rightAnswer" :disabled="isEdit" />
      </el-form-item>
      <el-form-item label="错误原因">
        <el-input v-model="form.errorReason" type="textarea" :rows="2" placeholder="例如：概念混淆" />
      </el-form-item>
      <el-form-item label="掌握标记">
        <el-select v-model="form.masteryMark" style="width: 160px">
          <el-option label="未掌握" value="未掌握" />
          <el-option label="模糊" value="模糊" />
          <el-option label="已掌握" value="已掌握" />
        </el-select>
      </el-form-item>
      <el-form-item :label="isEdit ? '知识点' : '知识点（1~3）'">
        <el-select
          v-model="form.kpIds"
          multiple
          :multiple-limit="3"
          collapse-tags
          clearable
          :placeholder="isEdit ? '留空表示不修改' : '至少选 1 个'"
          style="width: 100%"
        >
          <el-option v-for="kp in study.knowledgePoints" :key="kp.id" :label="kp.name" :value="kp.id" />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialog.visible = false">取消</el-button>
      <el-button type="primary" :loading="dialog.loading" @click="submitForm">保存</el-button>
    </template>
  </el-dialog>

  <!-- 新建知识点（仅教师） -->
  <el-dialog v-model="kpDialog.visible" title="新建知识点" width="420px">
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom: 12px"
      title="只有授课教师可以创建；其他人提交会返回 403。"
    />
    <el-form label-width="80px">
      <el-form-item label="名称" required>
        <el-input v-model="kpForm.name" placeholder="例如：函数依赖" />
      </el-form-item>
      <el-form-item label="所属父节点">
        <el-select v-model="kpForm.parentId" clearable placeholder="不选则为顶层" style="width: 100%">
          <el-option v-for="kp in study.knowledgePoints" :key="kp.id" :label="kp.name" :value="kp.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="说明">
        <el-input v-model="kpForm.description" type="textarea" :rows="2" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="kpDialog.visible = false">取消</el-button>
      <el-button type="primary" :loading="kpDialog.loading" @click="createKp">创建</el-button>
    </template>
  </el-dialog>
</template>
