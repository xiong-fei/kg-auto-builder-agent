<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { UploadFilled, Search, Document, Lightning, Right } from '@element-plus/icons-vue'
import { documentApi } from '@/api/document'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import { shortHash, highlightEvidenceText } from '@/utils/format'
import type { DocumentChunkVO, DocumentVO } from '@/types/kg'

const store = useWorkbenchStore()

const uploading = ref(false)
const loadingSamples = ref(false)
const loadingChunks = ref(false)
const startingRun = ref(false)

const activeDocId = ref<number | null>(null)
const chunks = ref<DocumentChunkVO[]>([])
const chunkKeyword = ref('')
const expandedChunkIds = ref<Set<number>>(new Set())
const userGoal = ref('构建星海微电网综合能源枢纽知识图谱，重点关联站点、储能设备、故障场景、应急预案与运维专班')
const isDragging = ref(false)
const fileInputRef = ref<HTMLInputElement | null>(null)

const activeDoc = computed(
  () => store.documents.find((d) => d.id === activeDocId.value) ?? null
)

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
      `#${c.chunkIndex}`.includes(kw) ||
      `p${c.pageStart}`.includes(kw)
  )
})

async function ensureActiveProject(): Promise<number> {
  if (store.activeProjectId) return store.activeProjectId
  const created = await store.createProject({
    name: '星海微电网知识图谱',
    domain: '能源微电网',
    description: '通用知识图谱自动构建 Agent 演示项目',
    graphStoreType: 'NEO4J'
  })
  return created.id
}

async function selectDocForPreview(doc: DocumentVO) {
  activeDocId.value = doc.id
  expandedChunkIds.value = new Set()
  loadingChunks.value = true
  try {
    chunks.value = await documentApi.listChunks(doc.id)
  } catch (err) {
    chunks.value = []
    ElMessage.error(err instanceof Error ? err.message : '加载文档切片失败')
  } finally {
    loadingChunks.value = false
  }
}

watch(
  () => store.documents,
  (list) => {
    if (list.length === 0) {
      activeDocId.value = null
      chunks.value = []
      return
    }
    if (!activeDocId.value || !list.some((d) => d.id === activeDocId.value)) {
      void selectDocForPreview(list[0])
    }
  },
  { immediate: true }
)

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
    if (uploaded.length > 0) {
      void selectDocForPreview(uploaded[0])
    }
    ElMessage.success(`成功接入 ${uploaded.length} 份文档并完成页/行锚点切块与 pgvector 向量化`)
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
    if (loaded.length > 0) {
      void selectDocForPreview(loaded[0])
    }
    ElMessage.success(`已一键载入 ${loaded.length} 篇星海微电网演示样例文档！`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '载入演示样例失败')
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
    ElMessage.warning('请至少勾选 1 份文档后再启动自动建模 Agent')
    return
  }
  startingRun.value = true
  try {
    await store.startNewRun(store.selectedDocIds, userGoal.value.trim() || undefined)
    ElMessage.success('SchemaDiscoveryAgent 已启动，正在分析文档并生成本体草稿...')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '启动自动建模失败')
  } finally {
    startingRun.value = false
  }
}
</script>

<template>
  <div class="step1-page">
    <div class="split-body">
      <!-- Left 42%: Upload + Sample CTA + Document Checklist -->
      <section class="left-pane kg-card">
        <div class="pane-header">
          <div>
            <div class="pane-title">📄 文档接入与向量化</div>
            <div class="pane-sub">支持 PDF / DOCX / Markdown / TXT，自动提取页/行锚点并写入 pgvector</div>
          </div>
          <el-button
            type="primary"
            class="sample-cta"
            :icon="Lightning"
            :loading="loadingSamples"
            @click="handleLoadSamples"
          >
            ⚡ 一键载入演示样例（星海微电网 2 篇）
          </el-button>
        </div>

        <!-- Drag Upload Zone -->
        <div
          class="drop-zone"
          :class="{ dragging: isDragging }"
          @dragover.prevent="isDragging = true"
          @dragleave.prevent="isDragging = false"
          @drop.prevent="onDropFiles"
          @click="fileInputRef?.click()"
        >
          <input
            ref="fileInputRef"
            type="file"
            multiple
            accept=".pdf,.docx,.md,.txt"
            style="display: none"
            @change="onFileInputChange"
          />
          <el-icon class="drop-icon"><UploadFilled /></el-icon>
          <div class="drop-title">
            {{ uploading ? '正在解析文档、计算 SHA-256 并写入 pgvector...' : '拖拽文件至此，或点击选择本地文档上传' }}
          </div>
          <div class="drop-hint">支持 .pdf / .docx / .md / .txt，同内容自动 SHA-256 去重</div>
        </div>

        <!-- Document List Header -->
        <div class="list-toolbar">
          <el-checkbox
            :model-value="store.documents.length > 0 && store.selectedDocIds.length === store.documents.length"
            :indeterminate="store.selectedDocIds.length > 0 && store.selectedDocIds.length < store.documents.length"
            @change="(v: unknown) => toggleAllDocs(Boolean(v))"
          >
            全选参与建模（{{ store.selectedDocIds.length }} / {{ store.documents.length }}）
          </el-checkbox>
          <span class="list-tip">点击条目查看右侧定位切片</span>
        </div>

        <!-- Document Rows -->
        <div class="doc-list">
          <div
            v-for="doc in store.documents"
            :key="doc.id"
            class="doc-item"
            :class="{ active: activeDocId === doc.id }"
            @click="selectDocForPreview(doc)"
          >
            <div class="doc-check" @click.stop>
              <el-checkbox
                :model-value="store.selectedDocIds.includes(doc.id)"
                @change="(v: unknown) => toggleDocSelection(doc.id, Boolean(v))"
              />
            </div>
            <div class="doc-main">
              <div class="doc-top">
                <el-icon class="doc-icon"><Document /></el-icon>
                <span class="doc-name" :title="doc.filename">{{ doc.filename }}</span>
                <el-tag size="small" effect="plain">{{ doc.fileType || 'DOC' }}</el-tag>
              </div>
              <div class="doc-meta">
                <span class="meta-chip kg-mono">{{ doc.chunkCount }} 切片</span>
                <span class="meta-chip kg-mono" :title="doc.contentSha256">
                  SHA {{ shortHash(doc.contentSha256, 8) }}
                </span>
                <span
                  class="vector-badge"
                  :class="{ ready: doc.vectorStatus === 'READY' || doc.vectorStatus === 'EMBEDDED' || doc.vectorStatus === 'COMPLETED' }"
                >
                  pgvector: {{ doc.vectorStatus || 'READY' }}
                </span>
              </div>
            </div>
          </div>

          <el-empty
            v-if="store.documents.length === 0"
            description="暂未接入文档，推荐点击上方「⚡ 一键载入演示样例」快速体验"
            :image-size="68"
          />
        </div>
      </section>

      <!-- Right 58%: Anchored Chunk Stream -->
      <section class="right-pane kg-card">
        <div class="pane-header">
          <div>
            <div class="pane-title">
              🧩 定位切块流
              <span v-if="activeDoc" class="active-doc-name">· {{ activeDoc.filename }}</span>
            </div>
            <div class="pane-sub">
              每块均保留精确页码与行号锚点，供断点 2 原文复核与 GraphRAG 问答溯源高亮
            </div>
          </div>
          <el-input
            v-model="chunkKeyword"
            size="small"
            clearable
            placeholder="过滤切片关键词或行号..."
            style="width: 210px"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>
        </div>

        <div v-loading="loadingChunks" class="chunk-stream">
          <div v-for="chunk in filteredChunks" :key="chunk.id" class="chunk-card">
            <div class="chunk-head">
              <span class="anchor-pill kg-mono">
                #{{ chunk.chunkIndex }} · P{{ chunk.pageStart }} · L{{ chunk.lineStart }}-L{{ chunk.lineEnd }}
              </span>
              <div class="chunk-right-meta">
                <span class="emb-tag" :class="{ ok: chunk.hasEmbedding }">
                  {{ chunk.hasEmbedding ? '✓ 1024维向量就绪' : '待向量化' }}
                </span>
                <button
                  v-if="chunk.content.length > 220"
                  type="button"
                  class="expand-btn"
                  @click="toggleExpandChunk(chunk.id)"
                >
                  {{ isChunkExpanded(chunk.id) ? '收起' : '展开全文' }}
                </button>
              </div>
            </div>
            <div
              class="chunk-body"
              :class="{ clamped: !isChunkExpanded(chunk.id) && chunk.content.length > 220 }"
              v-html="
                chunkKeyword.trim()
                  ? highlightEvidenceText(chunk.content, [chunkKeyword.trim()])
                  : highlightEvidenceText(chunk.content, [])
              "
            />
          </div>

          <el-empty
            v-if="!loadingChunks && filteredChunks.length === 0"
            :description="activeDoc ? '没有匹配该关键词的切片' : '请在左侧选择一份文档查看定位切块'"
            :image-size="64"
          />
        </div>
      </section>
    </div>

    <!-- Bottom Fixed Action Bar -->
    <footer class="bottom-bar kg-card">
      <div class="bar-left">
        <div class="summary-pill">
          已选 <strong class="kg-mono">{{ selectedDocs.length }}</strong> 份文档 · 共
          <strong class="kg-mono">{{ totalSelectedChunks }}</strong> 个定位切片
        </div>
        <el-input
          v-model="userGoal"
          size="default"
          class="goal-input"
          placeholder="可选：用自然语言告诉 SchemaDiscoveryAgent 你的图谱构建目标..."
        />
      </div>
      <div class="bar-right">
        <el-button
          type="primary"
          size="large"
          :disabled="store.selectedDocIds.length === 0"
          :loading="startingRun"
          @click="handleStartModeling"
        >
          🚀 启动自动建模 Agent
          <el-icon style="margin-left: 6px"><Right /></el-icon>
        </el-button>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.step1-page {
  height: 100%;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow: hidden;
}

.split-body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 42% 1fr;
  gap: 14px;
}

.left-pane,
.right-pane {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: 14px;
  gap: 12px;
}

.pane-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.pane-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.active-doc-name {
  font-weight: 500;
  color: var(--kg-primary);
  font-size: 13px;
}

.pane-sub {
  font-size: 12px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.sample-cta {
  background: linear-gradient(135deg, #2563eb, #7c3aed);
  border: none;
  font-weight: 600;
}

.sample-cta:hover {
  opacity: 0.92;
}

.drop-zone {
  border: 1.5px dashed #93c5fd;
  background: #f8fafc;
  border-radius: 10px;
  padding: 16px 14px;
  text-align: center;
  cursor: pointer;
  transition: all 0.15s ease;
}

.drop-zone:hover,
.drop-zone.dragging {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.drop-icon {
  font-size: 26px;
  color: var(--kg-primary);
}

.drop-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
  margin-top: 4px;
}

.drop-hint {
  font-size: 11px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.list-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--kg-border);
}

.list-tip {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.doc-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.doc-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  transition: all 0.15s ease;
}

.doc-item:hover {
  border-color: #93c5fd;
}

.doc-item.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.doc-check {
  padding-top: 1px;
}

.doc-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.doc-top {
  display: flex;
  align-items: center;
  gap: 6px;
}

.doc-icon {
  color: var(--kg-primary);
  flex-shrink: 0;
}

.doc-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
}

.doc-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.meta-chip {
  font-size: 11px;
  color: var(--kg-text-secondary);
  background: #f1f5f9;
  padding: 1px 7px;
  border-radius: 6px;
}

.vector-badge {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 6px;
  background: #fffbeb;
  color: #b45309;
  font-weight: 500;
}

.vector-badge.ready {
  background: #ecfdf5;
  color: #047857;
}

.chunk-stream {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-right: 4px;
}

.chunk-card {
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  background: #f8fafc;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.chunk-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.anchor-pill {
  font-size: 11px;
  font-weight: 700;
  color: var(--kg-primary);
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  padding: 2px 8px;
  border-radius: 999px;
}

.chunk-right-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.emb-tag {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.emb-tag.ok {
  color: #059669;
  font-weight: 500;
}

.expand-btn {
  border: none;
  background: transparent;
  color: var(--kg-primary);
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
}

.chunk-body {
  font-size: 12.5px;
  line-height: 1.65;
  color: #1e293b;
  white-space: pre-wrap;
  word-break: break-word;
}

.chunk-body.clamped {
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.bottom-bar {
  flex-shrink: 0;
  padding: 10px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}

.bar-left {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
}

.summary-pill {
  font-size: 13px;
  color: var(--kg-text-secondary);
  white-space: nowrap;
  padding: 6px 12px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
}

.summary-pill strong {
  color: var(--kg-primary);
}

.goal-input {
  flex: 1;
  max-width: 560px;
}

.bar-right {
  flex-shrink: 0;
}
</style>
