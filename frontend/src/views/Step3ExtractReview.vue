<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowDown,
  Check,
  CircleCheck,
  Delete,
  List,
  Plus,
  Refresh,
  Right,
  Search,
  Setting,
  Share,
  WarningFilled
} from '@element-plus/icons-vue'
import { projectApi } from '@/api/project'
import { workflowApi, type BatchActionType } from '@/api/workflow'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import {
  EXTRACTION_PRESETS,
  formatConflictType,
  formatImportAction,
  getEntityDisplayName,
  getPropertyDisplayName,
  getRelationDisplayName,
  QUICK_REVIEW_REASONS,
  REVIEW_STATE_META,
  REVIEW_STATE_ORDER
} from '@/constants/theme'
import { extractConflictDiffs, highlightEvidenceText } from '@/utils/format'
import PreviewGraphCanvas from '@/components/graph/PreviewGraphCanvas.vue'
import RecordReviewDrawer from '@/components/review/RecordReviewDrawer.vue'
import StatusBanner from '@/components/common/StatusBanner.vue'
import type {
  ExtractionProfile,
  ExtractionRecordVO,
  PreviewGraphEdge,
  PreviewGraphNode,
  RecordKind,
  ReviewState
} from '@/types/kg'

const store = useWorkbenchStore()

// Top Focus Tabs: 'todo' (default) vs 'all'
const activeTab = ref<'todo' | 'all'>('todo')
const viewMode = ref<'list' | 'graph'>('list')

// Hidden Extraction Profile Drawer
const rulesDrawerOpen = ref(false)
const forceReextract = ref(false)
const savingProfile = ref(false)
const extracting = ref(false)

const profile = reactive<ExtractionProfile>({
  strictSchemaMode: true,
  enableDerivedRelations: true,
  dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
  conflictPolicy: 'MARK_CONFLICT',
  chunkSize: 900,
  chunkOverlap: 150,
  maxEntitiesPerChunk: 30,
  customInstructions:
    '保留数值单位（如 MW、MWh、kV、MVA）；如多份文档对同一站点或设备的容量、功率口径不一致，请保留双方原文证据并标记冲突。'
})

// Data state
const loadingPreview = ref(false)
const importing = ref(false)
const batchBusy = ref(false)
const resolvingId = ref<number | null>(null)

const filterState = ref<ReviewState | 'ALL'>('ALL')
const filterKind = ref<RecordKind | 'ALL'>('ALL')
const keyword = ref('')

// Keep full unfiltered records for todo queue + filtered view for 'all' tab
const allRecords = ref<ExtractionRecordVO[]>([])
const totalRecords = ref(0)
const statsByState = ref<Record<string, number>>({})
const graphNodes = ref<PreviewGraphNode[]>([])
const graphEdges = ref<PreviewGraphEdge[]>([])

// Per-card quick reason state
const cardReasons = reactive<Record<number, string>>({})

// Detail Drawer & Manual Create Modal
const drawerOpen = ref(false)
const activeRecord = ref<ExtractionRecordVO | null>(null)
const createDialogOpen = ref(false)
const creatingRecord = ref(false)
const newRecordForm = reactive({
  kind: 'ENTITY' as RecordKind,
  label: '',
  primaryKey: '',
  sourceLabel: '',
  sourcePrimaryKey: '',
  targetLabel: '',
  targetPrimaryKey: '',
  propsJson: '{\n  "name": ""\n}'
})

const isExtractingStage = computed(() => store.activeRun?.status === 'EXTRACTING_DATA')
const isImportingStage = computed(() => store.activeRun?.status === 'IMPORTING')

const todoRecords = computed(() => {
  return allRecords.value
    .filter(
      (r) =>
        r.reviewState === 'CONFLICT' ||
        r.reviewState === 'MISSING_ENDPOINT' ||
        r.reviewState === 'ERROR'
    )
    .sort((a, b) => {
      const pa = REVIEW_STATE_META[a.reviewState]?.priority ?? 99
      const pb = REVIEW_STATE_META[b.reviewState]?.priority ?? 99
      if (pa !== pb) return pa - pb
      return a.id - b.id
    })
})

const blockingCount = computed(() => {
  const fromStats =
    (statsByState.value.ERROR ?? 0) +
    (statsByState.value.MISSING_ENDPOINT ?? 0) +
    (statsByState.value.CONFLICT ?? 0)
  return Math.max(fromStats, todoRecords.value.length)
})

const hasMissingEndpoints = computed(
  () => (statsByState.value.MISSING_ENDPOINT ?? 0) > 0 || todoRecords.value.some((r) => r.reviewState === 'MISSING_ENDPOINT')
)

const hasConflicts = computed(
  () => (statsByState.value.CONFLICT ?? 0) > 0 || todoRecords.value.some((r) => r.reviewState === 'CONFLICT')
)

const hasErrors = computed(
  () => (statsByState.value.ERROR ?? 0) > 0 || todoRecords.value.some((r) => r.reviewState === 'ERROR')
)

const filteredAllRecords = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return [...allRecords.value]
    .filter((r) => {
      if (filterState.value && filterState.value !== 'ALL' && r.reviewState !== filterState.value) return false
      if (filterKind.value && filterKind.value !== 'ALL' && r.kind !== filterKind.value) return false
      if (kw) {
        const cnLabel = recordTypeName(r).toLowerCase()
        const hay = `${r.primaryKey} ${r.sourcePrimaryKey ?? ''} ${r.targetPrimaryKey ?? ''} ${cnLabel} ${JSON.stringify(r.properties || {})}`.toLowerCase()
        if (!hay.includes(kw)) return false
      }
      return true
    })
    .sort((a, b) => {
      const pa = REVIEW_STATE_META[a.reviewState]?.priority ?? 99
      const pb = REVIEW_STATE_META[b.reviewState]?.priority ?? 99
      if (pa !== pb) return pa - pb
      return a.id - b.id
    })
})

const canImport = computed(() => {
  if (!store.activeRunId) return false
  if (isExtractingStage.value || isImportingStage.value) return false
  if (allRecords.value.length === 0 && totalRecords.value === 0) return false
  return blockingCount.value === 0
})

const snapshotReusedText = computed(() => {
  const run = store.activeRun
  if (!run) return ''
  if (run.snapshotMessage) return run.snapshotMessage
  if (run.snapshotReused || (run.snapshotReuseCount && run.snapshotReuseCount > 0)) {
    return `已复用 ${run.snapshotReuseCount ?? '历史'} 份文档的抽取快照缓存，无需重复消耗模型额度。`
  }
  return ''
})

function recordTypeName(rec: ExtractionRecordVO): string {
  return rec.kind === 'ENTITY'
    ? getEntityDisplayName(rec.label, store.activeSchema)
    : getRelationDisplayName(rec.label, store.activeSchema)
}

function recordTitle(rec: ExtractionRecordVO): string {
  if (rec.kind === 'ENTITY') return rec.primaryKey || recordTypeName(rec)
  return `${rec.sourcePrimaryKey || '未知起点'} — ${recordTypeName(rec)} → ${rec.targetPrimaryKey || '未知终点'}`
}

function recordSnippets(rec: ExtractionRecordVO): string[] {
  const list: string[] = []
  if (rec.rawEvidence) list.push(...rec.rawEvidence)
  for (const loc of rec.sourceLocators || []) {
    if (loc.quote) list.push(loc.quote)
    if (loc.snippet) list.push(loc.snippet)
  }
  return list
}

function readablePropsSummary(rec: ExtractionRecordVO): string {
  const pairs = Object.entries(rec.properties || {})
    .filter(
      ([k, v]) =>
        !k.startsWith('_') &&
        k !== 'name' &&
        k !== 'rawValue' &&
        v !== null &&
        v !== undefined &&
        String(v).trim() !== ''
    )
    .slice(0, 3)
    .map(([k, v]) => `${getPropertyDisplayName(k)}：${v}`)
  return pairs.join(' · ') || '—'
}

async function loadProfile() {
  if (!store.activeProjectId) return
  try {
    const res = await projectApi.getExtractionProfile(store.activeProjectId)
    if (res) Object.assign(profile, res)
  } catch {
    // keep defaults
  }
}

async function saveProfile(silent = false) {
  if (!store.activeProjectId) return
  savingProfile.value = true
  try {
    await projectApi.saveExtractionProfile(store.activeProjectId, { ...profile })
    if (!silent) ElMessage.success('抽取规则已保存')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存抽取规则失败')
  } finally {
    savingProfile.value = false
  }
}

function applyPreset(presetId: string) {
  const found = EXTRACTION_PRESETS.find((p) => p.id === presetId)
  if (!found) return
  Object.assign(profile, found.patch)
  ElMessage.info(`已应用「${found.name}」`)
}

async function handleStartExtract() {
  if (!store.activeRunId) {
    ElMessage.warning('请先完成「导入文档」和「确认结构」')
    return
  }
  extracting.value = true
  try {
    await saveProfile(true)
    await workflowApi.startExtract(store.activeRunId, forceReextract.value)
    store.connectRunStream(store.activeRunId)
    await store.refreshRun(store.activeRunId, true)
    rulesDrawerOpen.value = false
    ElMessage.success('已开始批量抽取与数据核对')
    if (store.activeRun?.status === 'WAITING_DATA_REVIEW') {
      await loadPreviewAll()
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '启动数据抽取失败')
  } finally {
    extracting.value = false
  }
}

function computeLocalStats(list: ExtractionRecordVO[]): Record<string, number> {
  const counts: Record<string, number> = {
    ERROR: 0,
    MISSING_ENDPOINT: 0,
    CONFLICT: 0,
    DERIVED: 0,
    READY: 0,
    SKIPPED: 0
  }
  for (const r of list) {
    const st = r.reviewState || 'READY'
    counts[st] = (counts[st] ?? 0) + 1
  }
  return counts
}

async function loadPreviewList() {
  if (!store.activeRunId) return
  loadingPreview.value = true
  try {
    const res = await workflowApi.getPreview(store.activeRunId, {
      page: 1,
      size: 300
    })
    allRecords.value = res.items ?? []
    totalRecords.value = res.total ?? allRecords.value.length
    statsByState.value = res.stats ? { ...res.stats } : computeLocalStats(allRecords.value)
  } catch {
    allRecords.value = []
    statsByState.value = computeLocalStats([])
  } finally {
    loadingPreview.value = false
  }
}

async function loadPreviewGraph() {
  if (!store.activeRunId) return
  try {
    const res = await workflowApi.getPreviewGraph(store.activeRunId)
    graphNodes.value = res.nodes ?? []
    graphEdges.value = res.edges ?? []
    if (res.stateCounts) {
      statsByState.value = { ...res.stateCounts }
    }
  } catch {
    graphNodes.value = []
    graphEdges.value = []
  }
}

async function loadPreviewAll(syncRun = false) {
  await Promise.all([loadPreviewList(), loadPreviewGraph()])
  if (syncRun && store.activeRunId) {
    await store.refreshRun(store.activeRunId, true).catch(() => undefined)
  }
}

function openRecordDrawer(rec: ExtractionRecordVO) {
  activeRecord.value = rec
  drawerOpen.value = true
}

function handleGraphSelectRecord(payload: {
  recordId?: number
  kind: 'ENTITY' | 'RELATIONSHIP'
  elementId: string
}) {
  let found: ExtractionRecordVO | undefined
  if (payload.recordId) {
    found = allRecords.value.find((r) => r.id === payload.recordId)
  }
  if (!found) {
    found = allRecords.value.find(
      (r) => r.kind === payload.kind && (r.primaryKey === payload.elementId || String(r.id) === payload.elementId)
    )
  }
  if (found) {
    openRecordDrawer(found)
  }
}

async function resolveConflictChoice(
  rec: ExtractionRecordVO,
  field: string,
  chosenValue: string,
  labelHint: string
) {
  if (!store.activeRunId) return
  resolvingId.value = rec.id
  try {
    const nextProps = { ...(rec.properties || {}), [field]: chosenValue }
    const reason =
      (cardReasons[rec.id] || '').trim() || `人工核对原文后${labelHint}（${chosenValue}）`
    try {
      await workflowApi.reviewPreviewRecord(store.activeRunId, rec.id, {
        action: 'ACCEPT',
        resolvedProperties: nextProps,
        reviewReason: reason
      })
    } catch {
      await workflowApi.patchPreviewRecord(store.activeRunId, rec.id, {
        properties: nextProps,
        importAction: 'UPDATE',
        reviewState: 'READY',
        qualityReviewed: true,
        qualityReviewReason: reason
      })
    }
    ElMessage.success(`已确认「${rec.primaryKey}」的${getPropertyDisplayName(field)}为 ${chosenValue}`)
    await loadPreviewAll(true)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存裁决失败')
  } finally {
    resolvingId.value = null
  }
}

async function handleBatchAction(action: BatchActionType, labelText: string) {
  if (!store.activeRunId) return
  batchBusy.value = true
  try {
    const res = await workflowApi.batchPreviewAction(store.activeRunId, action)
    if (res.stats) statsByState.value = { ...res.stats }
    await loadPreviewAll(true)
    ElMessage.success(`${labelText}完成，共处理 ${res.affectedCount} 条`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : `${labelText}失败`)
  } finally {
    batchBusy.value = false
  }
}

function handleBatchCommand(cmd: BatchActionType) {
  const labels: Record<BatchActionType, string> = {
    DEDUPLICATE: '合并重复记录',
    UPDATE_EXISTING: '按新抽取覆盖已有',
    SKIP_EXISTING: '保留已有并跳过重复',
    COMPLETE_MISSING_ENDPOINTS: '一键补全缺失对象',
    SKIP_INVALID: '跳过校验错误项',
    DELETE: '删除选中项'
  }
  void handleBatchAction(cmd, labels[cmd] || '批量处理')
}

async function handleQuickSkip(rec: ExtractionRecordVO) {
  if (!store.activeRunId) return
  resolvingId.value = rec.id
  try {
    await workflowApi.patchPreviewRecord(store.activeRunId, rec.id, {
      importAction: 'SKIP',
      reviewState: 'SKIPPED',
      qualityReviewed: true,
      qualityReviewReason: (cardReasons[rec.id] || '').trim() || '人工确认跳过不入图'
    })
    // Optimistically update local state for instant tab badge & gate refresh
    allRecords.value = allRecords.value.map((item) =>
      item.id === rec.id ? { ...item, reviewState: 'SKIPPED', importAction: 'SKIP' } : item
    )
    statsByState.value = computeLocalStats(allRecords.value)
    if (activeRecord.value?.id === rec.id) {
      drawerOpen.value = false
      activeRecord.value = null
    }
    ElMessage.success(`已跳过「${recordTitle(rec)}」`)
    await loadPreviewAll(true)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '跳过失败')
  } finally {
    resolvingId.value = null
  }
}

async function handleDeleteRecord(rec: ExtractionRecordVO) {
  if (!store.activeRunId) return
  try {
    await ElMessageBox.confirm(`确定删除「${recordTitle(rec)}」吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
    await workflowApi.deletePreviewRecord(store.activeRunId, rec.id)
    // Optimistically prune local list & stats so badge and import gate unlock immediately
    allRecords.value = allRecords.value.filter((item) => item.id !== rec.id)
    totalRecords.value = Math.max(0, totalRecords.value - 1)
    statsByState.value = computeLocalStats(allRecords.value)
    if (activeRecord.value?.id === rec.id) {
      drawerOpen.value = false
      activeRecord.value = null
    }
    ElMessage.success('已删除该条候选数据')
    await loadPreviewAll(true)
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(err instanceof Error ? err.message : '删除失败')
    }
  }
}

async function handleCreateManualRecord() {
  if (!store.activeRunId) return
  if (!newRecordForm.label.trim()) {
    ElMessage.warning('请选择对象类型或关系类型')
    return
  }
  let parsedProps: Record<string, unknown> = {}
  try {
    parsedProps = newRecordForm.propsJson.trim() ? JSON.parse(newRecordForm.propsJson) : {}
  } catch {
    ElMessage.warning('属性格式有误，请检查 JSON')
    return
  }
  creatingRecord.value = true
  try {
    await workflowApi.createPreviewRecord(store.activeRunId, {
      kind: newRecordForm.kind,
      label: newRecordForm.label.trim(),
      primaryKey: newRecordForm.primaryKey.trim() || String(parsedProps.name || newRecordForm.label),
      sourceLabel: newRecordForm.kind === 'RELATIONSHIP' ? newRecordForm.sourceLabel.trim() : undefined,
      sourcePrimaryKey:
        newRecordForm.kind === 'RELATIONSHIP' ? newRecordForm.sourcePrimaryKey.trim() : undefined,
      targetLabel: newRecordForm.kind === 'RELATIONSHIP' ? newRecordForm.targetLabel.trim() : undefined,
      targetPrimaryKey:
        newRecordForm.kind === 'RELATIONSHIP' ? newRecordForm.targetPrimaryKey.trim() : undefined,
      properties: parsedProps
    })
    ElMessage.success('已新增候选数据')
    createDialogOpen.value = false
    await loadPreviewAll()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '新增失败')
  } finally {
    creatingRecord.value = false
  }
}

async function handleCompleteMissingSingle() {
  await handleBatchAction('COMPLETE_MISSING_ENDPOINTS', '补全缺失对象')
  drawerOpen.value = false
}

async function handleImportNeo4j() {
  if (!store.activeRunId) return
  importing.value = true
  try {
    const valRes = await workflowApi.validatePreview(store.activeRunId)
    if (valRes.summaryByState) {
      statsByState.value = valRes.summaryByState
    }
    if (!valRes.valid || valRes.blockingCount > 0) {
      ElMessage.warning(`还有 ${valRes.blockingCount} 项待确认数据，请先处理后再写入图谱`)
      activeTab.value = 'todo'
      await loadPreviewAll()
      return
    }

    const idempKey = `imp_${store.activeRunId}_v${valRes.previewVersion}`
    const importRes = await workflowApi.importToNeo4j(store.activeRunId, idempKey)
    await store.refreshRun(store.activeRunId, true)
    await store.refreshMetrics()
    const s = importRes.importSummary
    ElMessage.success(
      `图谱写入完成：新增 ${s.entitiesCreated ?? 0} 个对象、更新 ${s.entitiesUpdated ?? 0} 个对象、写入 ${s.relationsCreated ?? 0} 条关系`
    )
    store.setStep(4)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '写入知识图谱失败')
  } finally {
    importing.value = false
  }
}

watch(
  () => store.activeProjectId,
  () => {
    void loadProfile()
  },
  { immediate: true }
)

watch(
  () => [store.activeRunId, store.activeRun?.status],
  ([runId, status]) => {
    if (!runId) return
    if (status === 'WAITING_DATA_REVIEW' || status === 'COMPLETED') {
      void loadPreviewAll()
    }
  },
  { immediate: true }
)
</script>

<template>
  <div class="step3-page">
    <!-- Single Compressed Top Bar: 2 Focus Tabs + Right Actions -->
    <div class="step3-topbar">
      <div class="tabs-group">
        <button
          type="button"
          class="focus-tab"
          :class="{ active: activeTab === 'todo' }"
          @click="activeTab = 'todo'"
        >
          <span>待我处理</span>
          <span class="tab-count" :class="{ warn: blockingCount > 0 }">
            {{ blockingCount }}
          </span>
        </button>

        <button
          type="button"
          class="focus-tab"
          :class="{ active: activeTab === 'all' }"
          @click="activeTab = 'all'"
        >
          <span>全部数据</span>
          <span class="tab-count">{{ totalRecords || allRecords.length }}</span>
        </button>
      </div>

      <div class="topbar-actions">
        <el-dropdown
          v-if="allRecords.length > 0 && (hasConflicts || hasMissingEndpoints || hasErrors)"
          trigger="click"
          @command="(cmd: BatchActionType) => handleBatchCommand(cmd)"
        >
          <el-button size="default" :loading="batchBusy">
            批量处理
            <el-icon style="margin-left: 4px"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-if="hasMissingEndpoints" command="COMPLETE_MISSING_ENDPOINTS">
                一键补全缺失对象
              </el-dropdown-item>
              <el-dropdown-item v-if="hasConflicts" command="DEDUPLICATE">
                合并重复记录
              </el-dropdown-item>
              <el-dropdown-item v-if="hasConflicts" command="UPDATE_EXISTING">
                冲突项全部采用新值
              </el-dropdown-item>
              <el-dropdown-item v-if="hasConflicts" command="SKIP_EXISTING">
                冲突项全部保留原值
              </el-dropdown-item>
              <el-dropdown-item v-if="hasErrors" command="SKIP_INVALID" divided>
                跳过校验错误项
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>

        <el-button size="default" :icon="Setting" @click="rulesDrawerOpen = true">
          抽取规则与重抽
        </el-button>

        <el-tooltip
          :disabled="canImport"
          :content="
            blockingCount > 0
              ? `还差 ${blockingCount} 项待确认，处理完即可写入图谱`
              : '请先执行数据抽取'
          "
        >
          <span>
            <el-button
              type="primary"
              size="default"
              :disabled="!canImport"
              :loading="importing || isImportingStage"
              @click="handleImportNeo4j"
            >
              <span>{{ store.activeRun?.status === 'COMPLETED' ? '重新写入图谱' : '确认无误，写入图谱' }}</span>
              <el-icon style="margin-left: 5px"><Right /></el-icon>
            </el-button>
          </span>
        </el-tooltip>
      </div>
    </div>

    <!-- Single-Line Cache Reuse Hint -->
    <div v-if="snapshotReusedText" class="snapshot-strip">
      <el-icon><CircleCheck /></el-icon>
      <span>{{ snapshotReusedText }}</span>
    </div>

    <!-- Extracting Status Banner -->
    <StatusBanner
      v-if="isExtractingStage"
      tone="info"
      message="正在从文档中抽取对象与关系，并自动排查跨文档口径冲突和缺失关联，请稍候..."
      compact
    />

    <!-- Tab 1: Focused 760px Review Task Card Stream -->
    <div v-if="activeTab === 'todo'" v-loading="loadingPreview" class="todo-stage">
      <!-- No Extraction Yet -->
      <div v-if="!isExtractingStage && allRecords.length === 0" class="empty-hero">
        <div class="empty-title">尚未生成候选图谱数据</div>
        <div class="empty-sub">
          确认概念结构后，系统会自动抽取文档中的对象、属性与关系，并将存在冲突或缺失的条目集中展示在这里。
        </div>
        <el-button
          type="primary"
          size="large"
          :loading="extracting"
          :disabled="!store.activeRunId"
          @click="handleStartExtract"
        >
          <span>开始抽取数据</span>
          <el-icon style="margin-left: 5px"><Right /></el-icon>
        </el-button>
      </div>

      <!-- All Cleared State -->
      <div v-else-if="todoRecords.length === 0" class="empty-hero done">
        <div class="done-icon">
          <el-icon><CircleCheck /></el-icon>
        </div>
        <div class="empty-title">所有待确认项均已处理完毕</div>
        <div class="empty-sub">
          当前共 {{ totalRecords || allRecords.length }} 条候选数据，没有未决冲突或缺失对象，可以放心写入知识图谱。
        </div>
        <div class="done-actions">
          <el-button
            v-if="store.activeRun?.status !== 'COMPLETED'"
            type="primary"
            size="large"
            :loading="importing"
            @click="handleImportNeo4j"
          >
            <span>确认无误，写入图谱</span>
            <el-icon style="margin-left: 5px"><Right /></el-icon>
          </el-button>
          <el-button
            v-else
            type="primary"
            size="large"
            @click="store.setStep(4)"
          >
            <span>进入图谱探索与问答</span>
            <el-icon style="margin-left: 5px"><Right /></el-icon>
          </el-button>
          <el-button size="large" plain @click="activeTab = 'all'">
            查看全部 {{ totalRecords || allRecords.length }} 条数据
          </el-button>
        </div>
      </div>

      <!-- Centered 760px Task Cards -->
      <div v-else class="todo-stream">
        <div class="todo-stream-head">
          <span class="todo-lead">逐项确认以下差异与缺失，清零后即可安全写入知识图谱</span>
          <span class="todo-counter">剩余 {{ todoRecords.length }} 项待确认</span>
        </div>

        <transition-group name="card-fade" tag="div" class="todo-cards">
          <article
            v-for="rec in todoRecords"
            :key="rec.id"
            class="task-card kg-card"
            :class="`state-${rec.reviewState.toLowerCase()}`"
          >
            <!-- Card Top Meta -->
            <div class="tc-head">
              <div class="tc-head-left">
                <span
                  class="state-badge"
                  :style="{
                    color: REVIEW_STATE_META[rec.reviewState].color,
                    backgroundColor: REVIEW_STATE_META[rec.reviewState].bg,
                    borderColor: REVIEW_STATE_META[rec.reviewState].border
                  }"
                >
                  {{ REVIEW_STATE_META[rec.reviewState].label }}
                </span>
                <span class="tc-type">{{ recordTypeName(rec) }}</span>
                <span v-if="formatConflictType(rec.conflictType)" class="tc-sub-tag">
                  {{ formatConflictType(rec.conflictType) }}
                </span>
              </div>
              <el-button size="small" link type="primary" @click="openRecordDrawer(rec)">
                详细编辑
              </el-button>
            </div>

            <div class="tc-title">{{ recordTitle(rec) }}</div>

            <!-- Case A: CONFLICT -> Side-by-Side Comparison + Inline Highlight + Instant Verdict -->
            <template v-if="rec.reviewState === 'CONFLICT'">
              <div
                v-for="diff in extractConflictDiffs(rec)"
                :key="diff.field"
                class="conflict-compare"
              >
                <div class="cc-field-label">
                  冲突字段：<strong>{{ getPropertyDisplayName(diff.field) }}</strong>
                </div>
                <div class="cc-cards">
                  <div class="cc-side">
                    <div class="cc-source">{{ diff.oldSource || '原值口径' }}</div>
                    <div class="cc-value">{{ diff.oldValue }}</div>
                    <el-button
                      size="default"
                      plain
                      :loading="resolvingId === rec.id"
                      @click="resolveConflictChoice(rec, diff.field, diff.oldValue, '保留原值')"
                    >
                      保留原值 ({{ diff.oldValue }})
                    </el-button>
                  </div>

                  <div class="cc-side recommended">
                    <div class="cc-source">{{ diff.newSource || '新文档口径' }}</div>
                    <div class="cc-value primary">{{ diff.newValue }}</div>
                    <el-button
                      size="default"
                      type="primary"
                      :loading="resolvingId === rec.id"
                      @click="resolveConflictChoice(rec, diff.field, diff.newValue, '采用新值')"
                    >
                      采用新值 ({{ diff.newValue }})
                    </el-button>
                  </div>
                </div>
              </div>

              <!-- Fallback if conflict has no structured diff pair -->
              <div v-if="extractConflictDiffs(rec).length === 0" class="generic-conflict-row">
                <div class="generic-msg">
                  {{ rec.validationErrors?.[0] || '该条目与已有记录存在差异，请打开详情核对后确认。' }}
                </div>
                <div class="generic-acts">
                  <el-button type="primary" size="small" @click="openRecordDrawer(rec)">
                    核对并裁决
                  </el-button>
                  <el-button size="small" @click="handleQuickSkip(rec)">跳过不写入</el-button>
                </div>
              </div>

              <!-- Clean Evidence Excerpts with Yellow Highlight -->
              <div v-if="(rec.sourceLocators?.length || 0) > 0" class="tc-evidences">
                <div
                  v-for="(loc, idx) in (rec.sourceLocators || []).slice(0, 2)"
                  :key="idx"
                  class="tc-ev-item"
                >
                  <div class="tc-ev-meta">
                    <span class="ev-file">{{ loc.filename || `来源文档 ${idx + 1}` }}</span>
                    <span class="ev-pos">
                      第 {{ loc.pageStart ?? 1 }} 页 · 第 {{ loc.lineStart ?? 1 }}-{{ loc.lineEnd ?? loc.lineStart ?? 1 }} 行
                    </span>
                  </div>
                  <div
                    class="tc-ev-text"
                    v-html="
                      highlightEvidenceText(
                        loc.quote || loc.snippet || '',
                        recordSnippets(rec),
                        true
                      )
                    "
                  />
                </div>
              </div>

              <!-- Quick Reason Pills -->
              <div class="tc-reason-bar">
                <span class="reason-lbl">裁决理由：</span>
                <button
                  v-for="reason in QUICK_REVIEW_REASONS.slice(0, 3)"
                  :key="reason"
                  type="button"
                  class="reason-chip"
                  :class="{ active: cardReasons[rec.id] === reason }"
                  @click="cardReasons[rec.id] = cardReasons[rec.id] === reason ? '' : reason"
                >
                  {{ reason }}
                </button>
              </div>
            </template>

            <!-- Case B: MISSING_ENDPOINT -->
            <template v-else-if="rec.reviewState === 'MISSING_ENDPOINT'">
              <div class="plain-tip warn">
                <el-icon><WarningFilled /></el-icon>
                <span>
                  这条关系引用的「{{ rec.sourcePrimaryKey || rec.targetPrimaryKey }}」尚未出现在对象列表中，补全后即可连成完整链路。
                </span>
              </div>
              <div class="tc-actions">
                <el-button
                  type="primary"
                  size="default"
                  :loading="batchBusy"
                  @click="handleBatchAction('COMPLETE_MISSING_ENDPOINTS', '一键补全缺失对象')"
                >
                  一键补全缺失对象
                </el-button>
                <el-button size="default" plain @click="handleQuickSkip(rec)">
                  跳过这条关系
                </el-button>
              </div>
            </template>

            <!-- Case C: ERROR -->
            <template v-else>
              <div class="plain-tip err">
                <el-icon><WarningFilled /></el-icon>
                <span>{{ rec.validationErrors?.[0] || '该条目缺少必填字段或不符合结构要求。' }}</span>
              </div>
              <div class="tc-actions">
                <el-button type="primary" size="default" @click="openRecordDrawer(rec)">
                  编辑修正
                </el-button>
                <el-button size="default" plain @click="handleQuickSkip(rec)">
                  跳过不写入
                </el-button>
              </div>
            </template>
          </article>
        </transition-group>
      </div>
    </div>

    <!-- Tab 2: All Data (Light Filter + List / Graph Switch) -->
    <section v-else class="all-stage kg-card">
      <div class="all-toolbar">
        <div class="all-filters">
          <el-select v-model="filterState" size="small" style="width: 120px" placeholder="全部状态">
            <el-option label="全部状态" value="ALL" />
            <el-option
              v-for="st in REVIEW_STATE_ORDER"
              :key="st"
              :label="`${REVIEW_STATE_META[st].label} (${statsByState[st] ?? 0})`"
              :value="st"
            />
          </el-select>

          <el-select v-model="filterKind" size="small" style="width: 112px" placeholder="对象与关系">
            <el-option label="对象与关系" value="ALL" />
            <el-option label="仅对象" value="ENTITY" />
            <el-option label="仅关系" value="RELATIONSHIP" />
          </el-select>

          <el-input
            v-model="keyword"
            size="small"
            clearable
            placeholder="搜索名称、类型或属性..."
            style="width: 220px"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>

          <el-button size="small" :icon="Refresh" @click="loadPreviewAll">刷新</el-button>
        </div>

        <div class="all-right">
          <el-button size="small" plain :icon="Plus" @click="createDialogOpen = true">
            手工补充
          </el-button>

          <el-radio-group v-model="viewMode" size="small">
            <el-radio-button value="list">
              <el-icon style="vertical-align: -2px"><List /></el-icon> 列表
            </el-radio-button>
            <el-radio-button value="graph">
              <el-icon style="vertical-align: -2px"><Share /></el-icon> 预览图谱
            </el-radio-button>
          </el-radio-group>
        </div>
      </div>

      <div v-if="viewMode === 'list'" v-loading="loadingPreview" class="table-wrap">
        <el-table
          :data="filteredAllRecords"
          height="100%"
          row-key="id"
          @row-click="openRecordDrawer"
        >
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span
                class="state-badge"
                :style="{
                  color: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).color,
                  backgroundColor: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).bg,
                  borderColor: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).border
                }"
              >
                {{ (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).label }}
              </span>
            </template>
          </el-table-column>

          <el-table-column label="分类" width="146">
            <template #default="{ row }">
              <div class="kind-cell">
                <span class="kind-dot" :class="row.kind === 'ENTITY' ? 'ent' : 'rel'" />
                <span class="kind-cn">{{ recordTypeName(row) }}</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="名称 / 关系链路" min-width="230">
            <template #default="{ row }">
              <div class="pk-text">{{ recordTitle(row) }}</div>
            </template>
          </el-table-column>

          <el-table-column label="关键属性 / 说明" min-width="240">
            <template #default="{ row }">
              <div v-if="row.reviewState === 'CONFLICT' && extractConflictDiffs(row).length > 0" class="inline-diffs">
                <span
                  v-for="diff in extractConflictDiffs(row)"
                  :key="diff.field"
                  class="diff-pill"
                >
                  {{ getPropertyDisplayName(diff.field) }}：{{ diff.oldValue }} vs {{ diff.newValue }}
                </span>
              </div>
              <div v-else-if="row.validationErrors?.length" class="inline-err">
                {{ row.validationErrors[0] }}
              </div>
              <div v-else class="prop-preview">
                {{ readablePropsSummary(row) }}
              </div>
            </template>
          </el-table-column>

          <el-table-column label="写入方式" width="100">
            <template #default="{ row }">
              <span class="action-text">{{ formatImportAction(row.importAction) }}</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="136" fixed="right">
            <template #default="{ row }">
              <div class="row-actions" @click.stop>
                <el-button size="small" type="primary" link @click="openRecordDrawer(row)">
                  核对
                </el-button>
                <el-button
                  v-if="row.reviewState !== 'SKIPPED'"
                  size="small"
                  link
                  @click="handleQuickSkip(row)"
                >
                  跳过
                </el-button>
                <el-button
                  size="small"
                  type="danger"
                  link
                  :icon="Delete"
                  @click="handleDeleteRecord(row)"
                />
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div v-else class="graph-wrap">
        <PreviewGraphCanvas
          :nodes="graphNodes"
          :edges="graphEdges"
          :schema="store.activeSchema"
          :selected-record-id="activeRecord?.id ?? null"
          @select-record="handleGraphSelectRecord"
        />
      </div>
    </section>

    <!-- Hidden Drawer: Extraction Rules & Re-extract -->
    <el-drawer v-model="rulesDrawerOpen" title="抽取规则与重新抽取" size="460px">
      <div class="rules-drawer-body">
        <div class="rd-section">
          <div class="rd-title">推荐场景模板</div>
          <div class="preset-list">
            <button
              v-for="preset in EXTRACTION_PRESETS"
              :key="preset.id"
              type="button"
              class="preset-card"
              @click="applyPreset(preset.id)"
            >
              <div class="preset-top">
                <strong>{{ preset.name }}</strong>
                <span class="preset-tag">{{ preset.tag }}</span>
              </div>
              <div class="preset-desc">{{ preset.description }}</div>
            </button>
          </div>
        </div>

        <div class="rd-section">
          <div class="rd-title">自定义抽取要求</div>
          <el-input
            v-model="profile.customInstructions"
            type="textarea"
            :rows="4"
            placeholder="用自然语言说明需要保留的单位、冲突检测偏好或重点关注的信息..."
          />
        </div>

        <div class="rd-section switches">
          <el-checkbox v-model="profile.strictSchemaMode">
            严格按照已确认的概念结构抽取
          </el-checkbox>
          <el-checkbox v-model="profile.enableDerivedRelations">
            自动补充上下文隐含关系（标注为推理补充）
          </el-checkbox>
          <el-checkbox v-model="forceReextract">
            忽略历史快照缓存，强制重新抽取
          </el-checkbox>
        </div>

        <div class="rd-footer">
          <el-button :loading="savingProfile" @click="saveProfile(false)">仅保存规则</el-button>
          <el-button
            type="primary"
            :icon="Check"
            :loading="extracting || isExtractingStage"
            :disabled="!store.activeRunId"
            @click="handleStartExtract"
          >
            应用规则并重新抽取
          </el-button>
        </div>
      </div>
    </el-drawer>

    <!-- Record Detail Review Drawer -->
    <RecordReviewDrawer
      v-if="store.activeRunId"
      v-model="drawerOpen"
      :run-id="store.activeRunId"
      :record="activeRecord"
      :schema="store.activeSchema"
      @updated="loadPreviewAll(true)"
      @complete-missing-endpoint="handleCompleteMissingSingle"
    />

    <!-- Manual Add Candidate Record Dialog -->
    <el-dialog v-model="createDialogOpen" title="手工补充候选数据" width="460px">
      <el-form label-position="top">
        <el-form-item label="数据类型">
          <el-radio-group v-model="newRecordForm.kind">
            <el-radio-button value="ENTITY">对象</el-radio-button>
            <el-radio-button value="RELATIONSHIP">关系</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="newRecordForm.kind === 'ENTITY' ? '所属概念' : '关系类型'" required>
          <el-select
            v-if="newRecordForm.kind === 'ENTITY' && store.activeSchema?.entityTypes?.length"
            v-model="newRecordForm.label"
            filterable
            allow-create
            style="width: 100%"
            placeholder="选择概念类型"
          >
            <el-option
              v-for="e in store.activeSchema.entityTypes"
              :key="e.label"
              :label="getEntityDisplayName(e.label, store.activeSchema)"
              :value="e.label"
            />
          </el-select>
          <el-select
            v-else-if="newRecordForm.kind === 'RELATIONSHIP' && store.activeSchema?.relationTypes?.length"
            v-model="newRecordForm.label"
            filterable
            allow-create
            style="width: 100%"
            placeholder="选择关系类型"
          >
            <el-option
              v-for="r in store.activeSchema.relationTypes"
              :key="r.type"
              :label="getRelationDisplayName(r.type, store.activeSchema)"
              :value="r.type"
            />
          </el-select>
          <el-input v-else v-model="newRecordForm.label" placeholder="输入类型名称" />
        </el-form-item>
        <el-form-item label="对象名称" required>
          <el-input v-model="newRecordForm.primaryKey" placeholder="例如：星海一号磷酸铁锂储能站" />
        </el-form-item>
        <template v-if="newRecordForm.kind === 'RELATIONSHIP'">
          <el-form-item label="起点对象名称">
            <el-input v-model="newRecordForm.sourcePrimaryKey" placeholder="输入起点对象名称" />
          </el-form-item>
          <el-form-item label="终点对象名称">
            <el-input v-model="newRecordForm.targetPrimaryKey" placeholder="输入终点对象名称" />
          </el-form-item>
        </template>
        <el-form-item label="附加属性（JSON）">
          <el-input v-model="newRecordForm.propsJson" type="textarea" :rows="3" class="kg-mono" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="creatingRecord" @click="handleCreateManualRecord">
          确认添加
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.step3-page {
  height: 100%;
  padding: 12px 20px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow: hidden;
}

.step3-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-shrink: 0;
}

.tabs-group {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px;
  border-radius: 10px;
  background: #e2e8f0;
}

.focus-tab {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 14px;
  border-radius: 8px;
  border: none;
  background: transparent;
  color: var(--kg-text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
  font-family: inherit;
}

.focus-tab.active {
  background: #ffffff;
  color: var(--kg-text-primary);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}

.tab-count {
  font-size: 11.5px;
  padding: 0 7px;
  height: 18px;
  line-height: 18px;
  border-radius: 999px;
  background: #f1f5f9;
  color: var(--kg-text-secondary);
  font-weight: 600;
}

.tab-count.warn {
  background: #fef3c7;
  color: #b45309;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.snapshot-strip {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 12px;
  border-radius: 8px;
  background: #ecfdf5;
  border: 1px solid #bbf7d0;
  color: #065f46;
  font-size: 12.5px;
  flex-shrink: 0;
}

/* ===== Tab 1: Centered 760px Task Card Stream ===== */
.todo-stage {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  justify-content: center;
  padding: 8px 0 28px;
}

.empty-hero {
  margin: auto;
  max-width: 520px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 40px 24px;
}

.done-icon {
  width: 52px;
  height: 52px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #059669;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 28px;
}

.empty-title {
  font-size: 19px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.empty-sub {
  font-size: 13.5px;
  color: var(--kg-text-secondary);
  line-height: 1.65;
}

.done-actions {
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 10px;
}

.todo-stream {
  width: 100%;
  max-width: 760px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.todo-stream-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 2px;
}

.todo-lead {
  font-size: 13px;
  color: var(--kg-text-secondary);
}

.todo-counter {
  font-size: 12.5px;
  font-weight: 600;
  color: #b45309;
  background: #fffbeb;
  border: 1px solid #fde68a;
  padding: 2px 10px;
  border-radius: 999px;
}

.todo-cards {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.task-card {
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  transition: all 0.2s ease;
}

.task-card.state-conflict {
  border-left: 3px solid #f59e0b;
}

.task-card.state-missing_endpoint,
.task-card.state-error {
  border-left: 3px solid #dc2626;
}

.tc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.tc-head-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.state-badge {
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.tc-type {
  font-size: 12px;
  color: var(--kg-text-secondary);
  background: #f1f5f9;
  padding: 2px 8px;
  border-radius: 6px;
}

.tc-sub-tag {
  font-size: 11.5px;
  color: #b45309;
}

.tc-title {
  font-size: 16px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.conflict-compare {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cc-field-label {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
}

.cc-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.cc-side {
  padding: 14px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cc-side.recommended {
  border-color: #bfdbfe;
  background: #f8fbff;
}

.cc-source {
  font-size: 11.5px;
  color: var(--kg-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cc-value {
  font-size: 18px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.cc-value.primary {
  color: var(--kg-primary);
}

.generic-conflict-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #fffbeb;
}

.generic-msg {
  font-size: 13px;
  color: #92400e;
}

.generic-acts {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.tc-evidences {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tc-ev-item {
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.tc-ev-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
  color: var(--kg-text-muted);
}

.ev-file {
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.tc-ev-text {
  font-size: 12.5px;
  line-height: 1.65;
  color: #1e293b;
  white-space: pre-wrap;
}

.tc-reason-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.reason-lbl {
  font-size: 12px;
  color: var(--kg-text-muted);
}

.reason-chip {
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-secondary);
  font-size: 11.5px;
  padding: 3px 10px;
  border-radius: 999px;
  cursor: pointer;
  transition: all 0.14s ease;
}

.reason-chip:hover {
  border-color: var(--kg-primary);
  color: var(--kg-primary);
}

.reason-chip.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
  font-weight: 600;
}

.plain-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.5;
}

.plain-tip.warn {
  background: #fffbeb;
  color: #92400e;
}

.plain-tip.err {
  background: #fef2f2;
  color: #991b1b;
}

.tc-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* ===== Tab 2: All Data ===== */
.all-stage {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.all-toolbar {
  padding: 10px 14px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  flex-shrink: 0;
}

.all-filters,
.all-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.table-wrap,
.graph-wrap {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.kind-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.kind-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.kind-dot.ent {
  background: var(--kg-primary);
}

.kind-dot.rel {
  background: #0d9488;
}

.kind-cn {
  font-size: 13px;
  color: var(--kg-text-primary);
}

.pk-text {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.inline-diffs {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.diff-pill {
  font-size: 12px;
  color: #92400e;
  background: #fffbeb;
  border: 1px solid #fde68a;
  padding: 1px 8px;
  border-radius: 6px;
}

.inline-err {
  font-size: 12px;
  color: #b91c1c;
}

.prop-preview {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.action-text {
  font-size: 12px;
  color: var(--kg-text-secondary);
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

/* ===== Rules Drawer ===== */
.rules-drawer-body {
  display: flex;
  flex-direction: column;
  gap: 18px;
  height: 100%;
}

.rd-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.rd-section.switches {
  gap: 10px;
}

.rd-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.preset-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.preset-card {
  text-align: left;
  padding: 10px 12px;
  border-radius: 9px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  transition: all 0.15s ease;
  font-family: inherit;
}

.preset-card:hover {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.preset-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: var(--kg-text-primary);
}

.preset-tag {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #eff6ff;
  color: var(--kg-primary);
  font-weight: 600;
}

.preset-desc {
  margin-top: 4px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.rd-footer {
  margin-top: auto;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--kg-border);
}

.card-fade-leave-active {
  transition: all 0.22s ease;
}

.card-fade-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}
</style>
