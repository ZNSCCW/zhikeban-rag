<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useCourseStore } from '../stores/course'
import { errText } from '../api'

/**
 * 课程 / 资料页。
 *
 * ★ 原有：列表、新建课程、按课程看资料、登记资料元数据（只登记，不落地）。
 * ★ 新增（契约冻结）：
 *   · 邀请码加入课程 → `POST /api/courses/join`
 *   · 资料导入纯文本 → `POST /api/materials/{id}/ingest`（后端切片 + 嵌入）
 *   · 查看切片       → `GET  /api/materials/{id}/chunks`
 *   · 资料表新增「切片数」列：资料列表契约里没有这个字段，故只显示
 *     `ingest` / `chunks` 返回过的值，未查过的显示 "—"。
 */
const store = useCourseStore()

const busy = ref(false)
const selected = ref(null)
const courseForm = reactive({ name: '', semester: '2026-2027-1' })
const materialForm = reactive({ name: '', type: 'PDF', chapter: '' })
const joinForm = reactive({ inviteCode: '' })
const joining = ref(false)

/** 导入文本对话框。 */
const ingestDlg = reactive({
  visible: false,
  materialId: null,
  materialName: '',
  chapter: '',
  text: '',
  busy: false
})

/** 查看切片对话框。 */
const chunksDlg = reactive({
  visible: false,
  materialId: null,
  materialName: '',
  loading: false,
  rows: []
})

/** 某资料的切片数（后端列表已给 chunkCount；都拿不到时给 "—"，不瞎猜 0）。 */
function chunkCount(material) {
  const n = store.chunkCounts[material?.id] ?? material?.chunkCount
  return typeof n === 'number' ? n : '—'
}

async function refresh() {
  busy.value = true
  try {
    await store.loadCourses()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    busy.value = false
  }
}

async function createCourse() {
  if (!courseForm.name) return ElMessage.warning('课程名称不能为空')
  try {
    await store.createCourse({ name: courseForm.name, semester: courseForm.semester })
    courseForm.name = ''
    ElMessage.success('课程已创建')
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/** 邀请码加入课程：成功后刷新列表（新课程会出现在表格里）。 */
async function joinCourse() {
  const code = joinForm.inviteCode.trim()
  if (!code) return ElMessage.warning('请输入邀请码')
  joining.value = true
  try {
    const data = await store.joinCourse(code)
    joinForm.inviteCode = ''
    await refresh()
    ElMessage.success(`已加入课程：${data?.name ?? '（未返回课程名）'}`)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    joining.value = false
  }
}

async function pick(row) {
  selected.value = row
  try {
    await store.loadMaterials(row.id)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function createMaterial() {
  if (!selected.value) return ElMessage.warning('请先选一门课程')
  if (!materialForm.name) return ElMessage.warning('资料名称不能为空')
  try {
    await store.createMaterial({
      courseId: selected.value.id,
      name: materialForm.name,
      type: materialForm.type,
      chapter: materialForm.chapter || undefined,
      size: 0
    })
    materialForm.name = ''
    ElMessage.success('资料元数据已登记；可点该行的「导入文本」把正文切进知识库')
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

/** 打开导入对话框（章节默认沿用资料自带的 chapter）。 */
function openIngest(row) {
  ingestDlg.materialId = row.id
  ingestDlg.materialName = row.name
  ingestDlg.chapter = row.chapter || ''
  ingestDlg.text = ''
  ingestDlg.visible = true
}

/** 提交导入：后端切片 + 嵌入，返回切片数。 */
async function submitIngest() {
  if (!ingestDlg.text.trim()) return ElMessage.warning('请粘贴需要导入的纯文本')
  ingestDlg.busy = true
  try {
    const data = await store.ingestMaterial(ingestDlg.materialId, {
      text: ingestDlg.text,
      chapter: ingestDlg.chapter || undefined
    })
    ingestDlg.visible = false
    ElMessage.success(
      `已导入 ${data?.chunks ?? 0} 片（嵌入 ${data?.embedded ?? 0} 条 · ${data?.dim ?? 0} 维 · ${data?.charCount ?? 0} 字）`
    )
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    ingestDlg.busy = false
  }
}

/** 查看切片：顺带用 count 校准「切片数」列。 */
async function openChunks(row) {
  chunksDlg.materialId = row.id
  chunksDlg.materialName = row.name
  chunksDlg.rows = []
  chunksDlg.visible = true
  chunksDlg.loading = true
  try {
    const data = await store.loadChunks(row.id)
    chunksDlg.rows = data?.chunks ?? []
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    chunksDlg.loading = false
  }
}

onMounted(refresh)
</script>

<template>
  <el-row :gutter="16">
    <el-col :span="13">
      <el-card>
        <template #header>
          <strong>课程列表</strong>
          <el-tag type="info" size="small" style="margin-left: 8px">课程 / 选课</el-tag>
          <el-button size="small" style="float: right" :loading="busy" @click="refresh">刷新</el-button>
        </template>
        <el-table :data="store.courses" height="300" highlight-current-row @current-change="pick">
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="name" label="课程名称" />
          <el-table-column prop="semester" label="学期" width="130" />
          <el-table-column prop="inviteCode" label="邀请码" width="100" />
        </el-table>
        <el-divider />

        <el-form :inline="true">
          <el-form-item label="课程名">
            <el-input v-model="courseForm.name" placeholder="如：数据结构" style="width: 150px" />
          </el-form-item>
          <el-form-item label="学期">
            <el-input v-model="courseForm.semester" style="width: 140px" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" @click="createCourse">新建课程</el-button>
          </el-form-item>
        </el-form>

        <el-form :inline="true">
          <el-form-item label="邀请码">
            <el-input
              v-model="joinForm.inviteCode"
              placeholder="如：ABCD2345"
              style="width: 150px"
              @keyup.enter="joinCourse"
            />
          </el-form-item>
          <el-form-item>
            <el-button type="success" :loading="joining" @click="joinCourse">加入课程</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </el-col>

    <el-col :span="11">
      <el-card>
        <template #header>
          <strong>课程资料</strong>
          <el-tag v-if="selected" size="small" style="margin-left: 8px">{{ selected.name }}</el-tag>
          <el-tag v-else type="warning" size="small" style="margin-left: 8px">未选课程</el-tag>
          <el-tooltip content="切片数来自导入 / 查看切片的返回结果" placement="top">
            <el-tag type="info" size="small" style="margin-left: 8px">切片数</el-tag>
          </el-tooltip>
        </template>
        <el-table :data="store.materials" height="260">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="name" label="名称" show-overflow-tooltip />
          <el-table-column prop="type" label="类型" width="70" />
          <el-table-column label="切片数" width="80">
            <template #default="{ row }">
              <span>{{ chunkCount(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button size="small" text type="primary" @click="openIngest(row)">导入文本</el-button>
              <el-button size="small" text @click="openChunks(row)">查看切片</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-divider />
        <el-form :inline="true">
          <el-form-item label="名称">
            <el-input v-model="materialForm.name" placeholder="如：第1章.pdf" style="width: 140px" />
          </el-form-item>
          <el-form-item label="类型">
            <el-select v-model="materialForm.type" style="width: 100px">
              <el-option v-for="t in ['PDF', 'PPT', 'DOC', 'VIDEO']" :key="t" :label="t" :value="t" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" @click="createMaterial">登记资料</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </el-col>
  </el-row>

  <!-- 导入纯文本 -->
  <el-dialog v-model="ingestDlg.visible" title="导入文本（切片并写入向量）" width="640px">
    <el-form label-width="72px">
      <el-form-item label="资料">
        <el-tag type="info">{{ ingestDlg.materialName }}（#{{ ingestDlg.materialId }}）</el-tag>
      </el-form-item>
      <el-form-item label="章节">
        <el-input v-model="ingestDlg.chapter" placeholder="如：第1章（选填）" style="width: 240px" />
      </el-form-item>
      <el-form-item label="正文">
        <el-input
          v-model="ingestDlg.text"
          type="textarea"
          :rows="10"
          placeholder="粘贴从 PDF / PPT / Word 导出的纯文本；后端会按长度切片并逐片嵌入"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="ingestDlg.visible = false">取消</el-button>
      <el-button type="primary" :loading="ingestDlg.busy" @click="submitIngest">开始导入</el-button>
    </template>
  </el-dialog>

  <!-- 查看切片 -->
  <el-dialog v-model="chunksDlg.visible" title="切片预览" width="720px">
    <div style="margin-bottom: 8px; color: #909399; font-size: 12px">
      {{ chunksDlg.materialName }}（#{{ chunksDlg.materialId }}）· 共 {{ chunksDlg.rows.length }} 片
    </div>
    <el-table v-loading="chunksDlg.loading" :data="chunksDlg.rows" max-height="420">
      <el-table-column prop="chunkIndex" label="序号" width="80" />
      <el-table-column prop="chapter" label="章节" width="120" />
      <el-table-column prop="pageNo" label="页码" width="80" />
      <el-table-column prop="preview" label="预览" show-overflow-tooltip />
    </el-table>
    <el-empty
      v-if="!chunksDlg.loading && !chunksDlg.rows.length"
      description="还没有切片，先用「导入文本」导入正文"
      :image-size="60"
    />
    <template #footer>
      <el-button @click="chunksDlg.visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>
