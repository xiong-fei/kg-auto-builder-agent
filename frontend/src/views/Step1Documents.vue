<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  UploadFilled,
  Search,
  Document,
  Right,
  Connection,
  FolderOpened,
  Reading,
  Plus,
  View
} from '@element-plus/icons-vue'
import { documentApi } from '@/api/document'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import { formatFileType } from '@/constants/theme'
import { highlightEvidenceText } from '@/utils/format'
import type { DocumentChunkVO, DocumentVO } from '@/types/kg'

const store = useWorkbenchStore()

const uploading = ref(false)
const loadingSamples = ref(false)
const loadingChunks = ref(false)
const startingRun = ref(false)

const previewDrawerOpen = ref(false)
const previewDoc = ref<DocumentVO | null>(null)
const chunks = ref<DocumentChunkVO[]>([])
const chunkKeyword = ref('')
const expandedChunkIds = ref<Set<number>>(new Set())

const showGoalInput = ref(false)
const userGoal = ref('')
const isDragging = ref(false)
const fileInputRef = ref<HTMLInputElement | null>(null)

const hasDocuments = computed(() => store.documents.length > 0)

const selectedDocs = computed(() =>
  store.documents.filter((d) => store.selectedDocIds.includes(d.id))
)

const totalSelectedChunks = computed(() =>
  selectedDocs.value.reduce((acc, d) => acc + (d.chunkCount || 0), 0)
)

const filteredChunks = computed(() => {
  const kw = chunkKeyword.value.trim().toLowerCase()
  if (!kw) return chunks.value
  return chunks.value.filter(
    (c) =>
      c.content.toLowerCase().includes(kw) ||
      `第${c.chunkIndex + 1}段`.includes(kw) ||
      `p${c.pageStart}`.includes(kw)
  )
})

function docStatusLabel(status?: string): string {
  const s = (status || '').toUpperCase()
  if (!s || s === 'READY' || s === 'EMBEDDED' || s === 'COMPLETED') return '已就绪'
  if (s === 'PROCESSING' || s === 'PENDING') return '处理中'
  return '已接入'
}

async function ensureActiveProject(): Promise<number> {
  if (store.activeProjectId) return store.activeProjectId
  const created = await store.createProject({
    name: '星海微电网知识图谱',
    domain: '能源微电网',
    description: '知识图谱自动构建项目',
    graphStoreType: 'NEO4J'
  })
  return created.id
}

async function openPreviewDrawer(doc: DocumentVO) {
  previewDoc.value = doc
  previewDrawerOpen.value = true
  chunkKeyword.value = ''
  expandedChunkIds.value = new Set()
  loadingChunks.value = true
  try {
    chunks.value = await documentApi.listChunks(doc.id)
  } catch (err) {
    chunks.value = []
    ElMessage.error(err instanceof Error ? err.message : '加载文档分段内容失败')
  } finally {
    loadingChunks.value = false
  }
}

function toggleDocSelection(docId: number, checked: boolean) {
  const set = new Set(store.selectedDocIds)
  if (checked) set.add(docId)
  else set.delete(docId)
  store.selectedDocIds = Array.from(set)
}

function toggleAllDocs(checked: boolean) {
  store.selectedDocIds = checked ? store.documents.map((d) => d.id) : []
}

async function handleFilesUpload(fileList: FileList | File[]) {
  const files = Array.from(fileList)
  if (files.length === 0) return
  uploading.value = true
  try {
    const pid = await ensureActiveProject()
    const uploaded = await documentApi.upload(pid, files)
    await store.fetchDocuments(pid)
    await store.refreshMetrics()
    ElMessage.success(`已导入 ${uploaded.length} 份文档，分段整理完成`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '文档上传失败')
  } finally {
    uploading.value = false
    if (fileInputRef.value) fileInputRef.value.value = ''
  }
}

function onDropFiles(e: DragEvent) {
  isDragging.value = false
  if (e.dataTransfer?.files?.length) {
    void handleFilesUpload(e.dataTransfer.files)
  }
}

function onFileInputChange(e: Event) {
  const input = e.target as HTMLInputElement
  if (input.files?.length) {
    void handleFilesUpload(input.files)
  }
}

async function handleLoadSamples() {
  loadingSamples.value = true
  try {
    const pid = await ensureActiveProject()
    const loaded = await documentApi.loadSamples(pid)
    await store.fetchDocuments(pid)
    await store.refreshMetrics()
    store.selectedDocIds = store.documents.map((d) => d.id)
    ElMessage.success(`已载入 ${loaded.length} 份星海微电网演示文档`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '载入样例文档失败')
  } finally {
    loadingSamples.value = false
  }
}

function toggleExpandChunk(id: number) {
  const next = new Set(expandedChunkIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  expandedChunkIds.value = next
}

function isChunkExpanded(id: number): boolean {
  return expandedChunkIds.value.has(id)
}

async function handleStartModeling() {
  if (store.selectedDocIds.length === 0) {
    ElMessage.warning('请先勾选至少 1 份文档')
    return
  }
  startingRun.value = true
  try {
    await store.startNewRun(store.selectedDocIds, userGoal.value.trim() || undefined)
    ElMessage.success('已开始分析文档结构，正在整理概念与关系')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '启动文档结构分析失败')
  } finally {
    startingRun.value = false
  }
}
</script>

<template>
  <div class="step1-page">
    <input
      ref="fileInputRef"
      type="file"
      multiple
      accept=".pdf,.docx,.md,.txt"
      style="display: none"
      @change="onFileInputChange"
    />

    <!-- State A: Empty Documents -> Spacious Centered Hero -->
    <div v-if="!hasDocuments" class="hero-stage">
      <div class="hero-content">
        <div class="hero-icon-wrap">
          <el-icon class="hero-icon"><Connection /></el-icon>
        </div>

        <h1 class="hero-title">把业务文档自动变成知识图谱</h1>
        <p class="hero-subtitle">
          上传文档后，自动梳理概念结构、核对数据冲突并建图，建完即可问答溯源
        </p>

        <div class="action-cards">
          <!-- Primary Recommended Sample Card -->
          <button
            type="button"
            class="action-card primary-card"
            :disabled="loadingSamples || uploading"
            @click="handleLoadSamples"
          >
            <span class="rec-tag">推荐体验</span>
            <div class="card-icon primary">
              <el-icon><Reading /></el-icon>
            </div>
            <div class="card-title">体验星海微电网样例</div>
            <div class="card-desc">
              内置 2 份含跨文档口径冲突与应急故障链路的脱敏文档，3 分钟完整走通建图与溯源问答
            </div>
            <div class="card-cta">
              <span>{{ loadingSamples ? '正在载入样例文档...' : '一键载入并开始' }}</span>
              <el-icon><Right /></el-icon>
            </div>
          </button>

          <!-- Secondary Local Upload Card (Click & Drag) -->
          <div
            class="action-card upload-card"
            :class="{ dragging: isDragging }"
            role="button"
            tabindex="0"
            @dragover.prevent="isDragging = true"
            @dragleave.prevent="isDragging = false"
            @drop.prevent="onDropFiles"
            @click="fileInputRef?.click()"
            @keyup.enter="fileInputRef?.click()"
          >
            <div class="card-icon">
              <el-icon><UploadFilled /></el-icon>
            </div>
            <div class="card-title">上传本地文档</div>
            <div class="card-desc">
              点击选择或直接将 PDF、Word、Markdown、TXT 文件拖入此处，系统会自动分段并保留原文出处
            </div>
            <div class="card-cta muted">
              <span>{{ uploading ? '正在整理上传文档...' : '支持多文件批量上传' }}</span>
              <el-icon><FolderOpened /></el-icon>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- State B: Documents Ready -> Clean Centered Single Column (max-width 840px) -->
    <div v-else class="docs-stage">
      <div class="docs-container">
        <!-- Top Header Row -->
        <div class="docs-header">
          <div>
            <h2 class="docs-title">已导入的业务文档</h2>
            <p class="docs-sub">
              勾选需要参与建图的文档，系统会从中提炼核心概念、关系结构并保留原文页行出处
            </p>
          </div>
          <div class="header-btns">
            <el-button
              :icon="UploadFilled"
              :loading="uploading"
              @click="fileInputRef?.click()"
            >
              继续上传
            </el-button>
            <el-button
              :icon="Reading"
              :loading="loadingSamples"
              @click="handleLoadSamples"
            >
              载入样例
            </el-button>
          </div>
        </div>

        <!-- Select-All Bar -->
        <div class="list-control-bar">
          <el-checkbox
            :model-value="store.documents.length > 0 && store.selectedDocIds.length === store.documents.length"
            :indeterminate="store.selectedDocIds.length > 0 && store.selectedDocIds.length < store.documents.length"
            @change="(v: unknown) => toggleAllDocs(Boolean(v))"
          >
            已选 {{ selectedDocs.length }} / {{ store.documents.length }} 份文档（共 {{ totalSelectedChunks }} 段内容）
          </el-checkbox>
        </div>

        <!-- Clean Document Cards -->
        <div
          class="doc-card-list"
          :class="{ dragging: isDragging }"
          @dragover.prevent="isDragging = true"
          @dragleave.prevent="isDragging = false"
          @drop.prevent="onDropFiles"
        >
          <div
            v-for="doc in store.documents"
            :key="doc.id"
            class="doc-card"
            :class="{ selected: store.selectedDocIds.includes(doc.id) }"
            @click="toggleDocSelection(doc.id, !store.selectedDocIds.includes(doc.id))"
          >
            <div class="doc-left" @click.stop>
              <el-checkbox
                :model-value="store.selectedDocIds.includes(doc.id)"
                @change="(v: unknown) => toggleDocSelection(doc.id, Boolean(v))"
              />
            </div>

            <div class="doc-icon-box">
              <el-icon><Document /></el-icon>
            </div>

            <div class="doc-info">
              <div class="doc-name" :title="doc.filename">{{ doc.filename }}</div>
              <div class="doc-meta">
                <span>{{ formatFileType(doc.fileType) }}</span>
                <span class="meta-dot">·</span>
                <span>已拆分为 {{ doc.chunkCount }} 段</span>
                <span class="meta-dot">·</span>
                <span class="status-ok">{{ docStatusLabel(doc.vectorStatus) }}</span>
              </div>
            </div>

            <div class="doc-right" @click.stop>
              <el-button
                size="small"
                plain
                :icon="View"
                @click="openPreviewDrawer(doc)"
              >
                预览分段内容
              </el-button>
            </div>
          </div>
        </div>

        <!-- Optional Goal Collapsible Link -->
        <div class="goal-block">
          <button
            v-if="!showGoalInput"
            type="button"
            class="goal-toggle-btn"
            @click="showGoalInput = true"
          >
            <el-icon><Plus /></el-icon>
            <span>补充建模重点（可选）</span>
          </button>

          <div v-else class="goal-input-box">
            <div class="goal-head">
              <span class="goal-label">建模重点说明（可选）</span>
              <button type="button" class="goal-collapse" @click="showGoalInput = false">收起</button>
            </div>
            <el-input
              v-model="userGoal"
              type="textarea"
              :rows="2"
              placeholder="例如：重点关注电站与设备之间的供电关系、故障场景及对应应急预案与责任团队"
            />
          </div>
        </div>

        <!-- Bottom Action Row -->
        <div class="bottom-actions">
          <el-button
            type="primary"
            size="large"
            class="primary-go-btn"
            :disabled="store.selectedDocIds.length === 0"
            :loading="startingRun"
            @click="handleStartModeling"
          >
            <span>开始分析文档结构</span>
            <el-icon style="margin-left: 6px"><Right /></el-icon>
          </el-button>

          <el-button
            v-if="store.hasBuiltGraph"
            size="large"
            plain
            @click="store.setStep(4)"
          >
            <span>直接查看已有图谱</span>
            <el-icon style="margin-left: 4px"><Right /></el-icon>
          </el-button>
        </div>
      </div>
    </div>

    <!-- Segment Content Preview Drawer -->
    <el-drawer
      v-model="previewDrawerOpen"
      size="540px"
      :title="previewDoc ? `分段内容预览 · ${previewDoc.filename}` : '分段内容预览'"
    >
      <div class="preview-drawer-body">
        <div class="preview-toolbar">
          <span class="preview-count">
            共 {{ chunks.length }} 段，已保留原文页码与行号定位
          </span>
          <el-input
            v-model="chunkKeyword"
            size="small"
            clearable
            placeholder="搜索段落关键词..."
            style="width: 200px"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>
        </div>

        <div v-loading="loadingChunks" class="chunk-list">
          <div v-for="chunk in filteredChunks" :key="chunk.id" class="chunk-item">
            <div class="chunk-top">
              <span class="chunk-idx">第 {{ chunk.chunkIndex + 1 }} 段</span>
              <span class="chunk-anchor kg-mono">
                第 {{ chunk.pageStart }} 页 · 第 {{ chunk.lineStart }}-{{ chunk.lineEnd }} 行
              </span>
            </div>
            <div
              class="chunk-text"
              :class="{ clamped: !isChunkExpanded(chunk.id) && chunk.content.length > 260 }"
              v-html="
                highlightEvidenceText(
                  chunk.content,
                  chunkKeyword.trim() ? [chunkKeyword.trim()] : [],
                  true
                )
              "
            />
            <button
              v-if="chunk.content.length > 260"
              type="button"
              class="expand-link"
              @click="toggleExpandChunk(chunk.id)"
            >
              {{ isChunkExpanded(chunk.id) ? '收起内容' : '展开全文' }}
            </button>
          </div>

          <el-empty
            v-if="!loadingChunks && filteredChunks.length === 0"
            description="没有匹配该关键词的段落"
            :image-size="56"
          />
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.step1-page {
  height: 100%;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}

/* ===== Empty State Hero ===== */
.hero-stage {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 24px 64px;
}

.hero-content {
  width: 100%;
  max-width: 780px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.hero-icon-wrap {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 20px;
}

.hero-icon {
  font-size: 26px;
}

.hero-title {
  margin: 0;
  font-size: 30px;
  font-weight: 700;
  color: var(--kg-text-primary);
  letter-spacing: -0.02em;
  line-height: 1.3;
}

.hero-subtitle {
  margin: 12px 0 0;
  font-size: 15px;
  color: var(--kg-text-secondary);
  line-height: 1.65;
  max-width: 560px;
}

.action-cards {
  margin-top: 36px;
  width: 100%;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
}

.action-card {
  position: relative;
  text-align: left;
  padding: 26px 24px;
  border-radius: 14px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 10px;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.03);
  transition: all 0.18s ease;
  font-family: inherit;
}

.action-card:hover:not(:disabled) {
  transform: translateY(-2px);
  border-color: var(--kg-primary);
  box-shadow: 0 10px 24px rgba(37, 99, 235, 0.09);
}

.action-card:disabled {
  opacity: 0.65;
  cursor: wait;
}

.primary-card {
  border-color: #bfdbfe;
  background: linear-gradient(180deg, #f8fbff 0%, #ffffff 100%);
}

.upload-card.dragging {
  border-color: var(--kg-primary);
  border-style: dashed;
  background: var(--kg-primary-soft);
}

.rec-tag {
  position: absolute;
  top: 16px;
  right: 16px;
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 9px;
  border-radius: 999px;
  background: #eff6ff;
  color: var(--kg-primary);
  border: 1px solid #dbeafe;
}

.card-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: #f1f5f9;
  color: var(--kg-text-secondary);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
}

.card-icon.primary {
  background: var(--kg-primary);
  color: #ffffff;
}

.card-title {
  font-size: 16.5px;
  font-weight: 700;
  color: var(--kg-text-primary);
  margin-top: 4px;
}

.card-desc {
  font-size: 13.5px;
  color: var(--kg-text-secondary);
  line-height: 1.6;
  flex: 1;
}

.card-cta {
  margin-top: 8px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--kg-primary);
}

.card-cta.muted {
  color: var(--kg-text-secondary);
}

/* ===== Documents Ready Centered Single Column ===== */
.docs-stage {
  flex: 1;
  padding: 28px 24px 48px;
  display: flex;
  justify-content: center;
}

.docs-container {
  width: 100%;
  max-width: 840px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.docs-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.docs-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.docs-sub {
  margin: 5px 0 0;
  font-size: 13.5px;
  color: var(--kg-text-secondary);
}

.header-btns {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.list-control-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 4px;
}

.doc-card-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-radius: 12px;
  transition: background 0.15s ease;
}

.doc-card-list.dragging {
  outline: 2px dashed var(--kg-primary);
  outline-offset: 6px;
  background: var(--kg-primary-soft);
}

.doc-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 12px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  transition: all 0.16s ease;
}

.doc-card:hover {
  border-color: #cbd5e1;
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.04);
}

.doc-card.selected {
  border-color: #93c5fd;
  background: #fafcff;
}

.doc-icon-box {
  width: 38px;
  height: 38px;
  border-radius: 9px;
  background: #eff6ff;
  color: var(--kg-primary);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  flex-shrink: 0;
}

.doc-info {
  flex: 1;
  min-width: 0;
}

.doc-name {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-meta {
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--kg-text-muted);
}

.meta-dot {
  color: #cbd5e1;
}

.status-ok {
  color: #059669;
  font-weight: 500;
}

.doc-right {
  flex-shrink: 0;
}

.goal-block {
  padding-top: 2px;
}

.goal-toggle-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: none;
  background: transparent;
  padding: 4px 2px;
  font-size: 13px;
  color: var(--kg-text-muted);
  cursor: pointer;
  transition: color 0.15s ease;
}

.goal-toggle-btn:hover {
  color: var(--kg-primary);
}

.goal-input-box {
  background: #ffffff;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.goal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.goal-label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.goal-collapse {
  border: none;
  background: transparent;
  font-size: 12px;
  color: var(--kg-text-muted);
  cursor: pointer;
}

.goal-collapse:hover {
  color: var(--kg-primary);
}

.bottom-actions {
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 12px;
}

.primary-go-btn {
  padding-left: 24px;
  padding-right: 24px;
  font-weight: 600;
}

/* ===== Preview Drawer ===== */
.preview-drawer-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  height: 100%;
}

.preview-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--kg-border);
}

.preview-count {
  font-size: 12.5px;
  color: var(--kg-text-muted);
}

.chunk-list {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-right: 4px;
}

.chunk-item {
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  background: #f8fafc;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.chunk-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.chunk-idx {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.chunk-anchor {
  font-size: 11px;
  color: var(--kg-text-muted);
  background: #ffffff;
  border: 1px solid var(--kg-border);
  padding: 1px 8px;
  border-radius: 999px;
}

.chunk-text {
  font-size: 13px;
  line-height: 1.75;
  color: #1e293b;
  white-space: pre-wrap;
  word-break: break-word;
}

.chunk-text.clamped {
  display: -webkit-box;
  -webkit-line-clamp: 5;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.expand-link {
  align-self: flex-start;
  border: none;
  background: transparent;
  padding: 0;
  font-size: 12px;
  font-weight: 500;
  color: var(--kg-primary);
  cursor: pointer;
}

.expand-link:hover {
  text-decoration: underline;
}
</style>
