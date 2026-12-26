<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  CaretBottom,
  CaretRight,
  Delete,
  List,
  Plus,
  Refresh,
  Search,
  Share,
  Upload
} from '@element-plus/icons-vue'
import { projectApi } from '@/api/project'
import { workflowApi, type BatchActionType } from '@/api/workflow'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import {
  EXTRACTION_PRESETS,
  REVIEW_STATE_META,
  REVIEW_STATE_ORDER
} from '@/constants/theme'
import { extractConflictDiffs } from '@/utils/format'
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

// Collapsible Extraction Profile state
const profileExpanded = ref(true)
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
    '保留数值单位（如 MW、MWh、kV、MVA）；如多份文档对同一站点或设备的容量、功率口径不一致，请标记 CONFLICT 并保留双方原文证据。'
})

// Preview list & graph state
const viewMode = ref<'list' | 'graph'>('list')
const loadingPreview = ref(false)
const importing = ref(false)
const batchBusy = ref(false)

const filterState = ref<ReviewState | ''>('')
const filterKind = ref<RecordKind | ''>('')
const keyword = ref('')

const records = ref<ExtractionRecordVO[]>([])
const totalRecords = ref(0)
const statsByState = ref<Record<string, number>>({})
const graphNodes = ref<PreviewGraphNode[]>([])
const graphEdges = ref<PreviewGraphEdge[]>([])

// Drawer & Create Modal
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

const blockingCount = computed(() => {
  const errCnt = statsByState.value.ERROR ?? 0
  const missCnt = statsByState.value.MISSING_ENDPOINT ?? 0
  const confCnt = statsByState.value.CONFLICT ?? 0
  return errCnt + missCnt + confCnt
})

const canImport = computed(() => {
  if (!store.activeRunId) return false
  if (isExtractingStage.value || isImportingStage.value) return false
  if (totalRecords.value === 0 && records.value.length === 0) return false
  return blockingCount.value === 0
})

const sortedRecords = computed(() => {
  return [...records.value].sort((a, b) => {
    const pa = REVIEW_STATE_META[a.reviewState]?.priority ?? 99
    const pb = REVIEW_STATE_META[b.reviewState]?.priority ?? 99
    if (pa !== pb) return pa - pb
    return a.id - b.id
  })
})

const snapshotReusedText = computed(() => {
  const run = store.activeRun
  if (!run) return ''
  if (run.snapshotMessage) return run.snapshotMessage
  if (run.snapshotReused || (run.snapshotReuseCount && run.snapshotReuseCount > 0)) {
    return `命中 SHA-256 抽取快照缓存（复用 ${run.snapshotReuseCount ?? '历史'} 份文档抽取结果），大幅节省大模型 Token 与等待时间！`
  }
  return ''
})

async function loadProfile() {
  if (!store.activeProjectId) return
  try {
    const res = await projectApi.getExtractionProfile(store.activeProjectId)
    if (res) {
      Object.assign(profile, res)
    }
  } catch {
    // Keep defaults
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
  ElMessage.info(`已应用预设模板：${found.name}`)
}

async function handleStartExtract() {
  if (!store.activeRunId) {
    ElMessage.warning('请先完成 Step 1 文档接入与 Step 2 Schema 发布')
    return
  }
  extracting.value = true
  try {
    await saveProfile(true)
    await workflowApi.startExtract(store.activeRunId, forceReextract.value)
    store.connectRunStream(store.activeRunId)
    await store.refreshRun(store.activeRunId, true)
    ElMessage.success('批量抽取已启动，ExtractionAgent 与 QualityCriticAgent 正在协同作业...')
    if (store.activeRun?.status === 'WAITING_DATA_REVIEW') {
      profileExpanded.value = false
      await loadPreviewAll()
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '启动批量抽取失败')
  } finally {
    extracting.value = false
  }
}

async function loadPreviewList() {
  if (!store.activeRunId) return
  loadingPreview.value = true
  try {
    const res = await workflowApi.getPreview(store.activeRunId, {
      kind: filterKind.value,
      reviewState: filterState.value,
      keyword: keyword.value.trim(),
      page: 1,
      size: 200
    })
    records.value = res.items ?? []
    totalRecords.value = res.total ?? records.value.length
    if (res.stats) {
      statsByState.value = res.stats
    }
  } catch {
    records.value = []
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
      statsByState.value = res.stateCounts
    }
  } catch {
    graphNodes.value = []
    graphEdges.value = []
  }
}

async function loadPreviewAll() {
  await Promise.all([loadPreviewList(), loadPreviewGraph()])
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
    found = records.value.find((r) => r.id === payload.recordId)
  }
  if (!found) {
    found = records.value.find(
      (r) => r.kind === payload.kind && (r.primaryKey === payload.elementId || String(r.id) === payload.elementId)
    )
  }
  if (found) {
    openRecordDrawer(found)
  } else {
    ElMessage.info('请切换筛选条件为「全部状态」后查看该图谱元素详情')
  }
}

async function handleBatchAction(action: BatchActionType, labelText: string) {
  if (!store.activeRunId) return
  batchBusy.value = true
  try {
    const res = await workflowApi.batchPreviewAction(store.activeRunId, action)
    if (res.stats) statsByState.value = res.stats
    await loadPreviewAll()
    ElMessage.success(`${labelText}完成，共处理 ${res.affectedCount} 条记录`)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : `${labelText}失败`)
  } finally {
    batchBusy.value = false
  }
}

async function handleQuickSkip(rec: ExtractionRecordVO) {
  if (!store.activeRunId) return
  try {
    await workflowApi.patchPreviewRecord(store.activeRunId, rec.id, {
      importAction: 'SKIP',
      reviewState: 'SKIPPED',
      qualityReviewed: true,
      qualityReviewReason: '列表一键跳过'
    })
    ElMessage.success(`已跳过「${rec.primaryKey || rec.label}」`)
    await loadPreviewAll()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '跳过失败')
  }
}

async function handleDeleteRecord(rec: ExtractionRecordVO) {
  if (!store.activeRunId) return
  try {
    await ElMessageBox.confirm(`确定删除候选记录「${rec.primaryKey || rec.label}」吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
    await workflowApi.deletePreviewRecord(store.activeRunId, rec.id)
    ElMessage.success('已删除该候选记录')
    await loadPreviewAll()
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(err instanceof Error ? err.message : '删除失败')
    }
  }
}

async function handleCreateManualRecord() {
  if (!store.activeRunId) return
  if (!newRecordForm.label.trim()) {
    ElMessage.warning('请填写实体标签或关系类型')
    return
  }
  let parsedProps: Record<string, unknown> = {}
  try {
    parsedProps = newRecordForm.propsJson.trim() ? JSON.parse(newRecordForm.propsJson) : {}
  } catch {
    ElMessage.warning('属性 JSON 格式不正确')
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
    ElMessage.success('已手工新增候选记录')
    createDialogOpen.value = false
    await loadPreviewAll()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '新增候选记录失败')
  } finally {
    creatingRecord.value = false
  }
}

async function handleCompleteMissingSingle() {
  await handleBatchAction('COMPLETE_MISSING_ENDPOINTS', '补建缺失端点')
  drawerOpen.value = false
}

async function handleImportNeo4j() {
  if (!store.activeRunId) return
  importing.value = true
  try {
    // 1. Validate preview to refresh validatedPreviewVersion guardrail
    const valRes = await workflowApi.validatePreview(store.activeRunId)
    if (valRes.summaryByState) {
      statsByState.value = valRes.summaryByState
    }
    if (!valRes.valid || valRes.blockingCount > 0) {
      ElMessage.warning(
        `校验未通过：仍有 ${valRes.blockingCount} 条阻断项（错误/缺失端点/未决冲突），请先处理后再导入！`
      )
      await loadPreviewAll()
      return
    }

    // 2. Idempotent import into Neo4j
    const idempKey = `imp_${store.activeRunId}_v${valRes.previewVersion}`
    const importRes = await workflowApi.importToNeo4j(store.activeRunId, idempKey)
    await store.refreshRun(store.activeRunId, true)
    await store.refreshMetrics()
    const s = importRes.importSummary
    ElMessage.success(
      `🚀 幂等入图成功！新建节点 ${s.entitiesCreated ?? 0}、更新 ${s.entitiesUpdated ?? 0}、关系 ${s.relationsCreated ?? 0}（耗时 ${s.durationMs ?? 0}ms）`
    )
    store.setStep(4)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '幂等导入 Neo4j 失败')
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
      profileExpanded.value = false
      void loadPreviewAll()
    }
  },
  { immediate: true }
)

watch([filterState, filterKind], () => {
  void loadPreviewList()
})
</script>

<template>
  <div class="step3-page">
    <!-- Collapsible Extraction Profile Card -->
    <section class="profile-card kg-card">
      <div class="profile-header" @click="profileExpanded = !profileExpanded">
        <div class="ph-left">
          <el-icon>
            <CaretBottom v-if="profileExpanded" />
            <CaretRight v-else />
          </el-icon>
          <span class="ph-title">⚙️ 抽取规则配置（Extraction Profile）</span>
          <span v-if="!profileExpanded" class="ph-summary">
            严格模式:{{ profile.strictSchemaMode ? '开' : '关' }} · 派生推理:{{ profile.enableDerivedRelations ? '开' : '关' }} · {{ profile.customInstructions.slice(0, 32) }}...
          </span>
        </div>
        <div class="ph-right" @click.stop>
          <el-switch
            v-model="forceReextract"
            size="small"
            active-text="强制重抽"
            style="margin-right: 8px"
          />
          <el-button
            type="primary"
            size="small"
            :loading="extracting || isExtractingStage"
            :disabled="!store.activeRunId"
            @click="handleStartExtract"
          >
            {{ records.length > 0 ? '🔄 重新执行批量抽取' : '⚡ 启动阶段 2 批量抽取' }}
          </el-button>
        </div>
      </div>

      <div v-show="profileExpanded" class="profile-body">
        <div class="preset-row">
          <span class="preset-lbl">一键预设模板：</span>
          <button
            v-for="preset in EXTRACTION_PRESETS"
            :key="preset.id"
            type="button"
            class="preset-chip"
            @click="applyPreset(preset.id)"
          >
            <strong>{{ preset.name }}</strong>
            <span class="preset-tag">{{ preset.tag }}</span>
          </button>
        </div>

        <div class="profile-grid">
          <el-input
            v-model="profile.customInstructions"
            type="textarea"
            :rows="2"
            placeholder="使用自然语言描述领域抽取偏好、数值单位保留要求、冲突标记规则..."
          />
          <div class="profile-switches">
            <el-checkbox v-model="profile.strictSchemaMode">严格遵循已发布 Schema</el-checkbox>
            <el-checkbox v-model="profile.enableDerivedRelations">开启隐含派生关系推理（✦ DERIVED）</el-checkbox>
            <el-button size="small" :loading="savingProfile" @click="saveProfile(false)">
              仅保存规则
            </el-button>
          </div>
        </div>
      </div>
    </section>

    <!-- Snapshot Token-Saving Banner -->
    <div v-if="snapshotReusedText" class="snapshot-banner">
      <span>🌿 {{ snapshotReusedText }}</span>
    </div>

    <!-- Extracting Status Banner -->
    <StatusBanner
      v-if="isExtractingStage"
      tone="info"
      status-text="ExtractionAgent 与 QualityCriticAgent 正在批量抽取与冲突体检..."
      reason-text="正在按切块并行抽取实体/三元组，并跨文档核对多口径数值差异与缺失端点"
      next-step-text="可在右侧 SSE 思维流实时观察每批抽取耗时，完成后自动挂起至断点 2"
      compact
    />

    <!-- Gate Warning Banner when blocking > 0 -->
    <StatusBanner
      v-else-if="records.length > 0 && blockingCount > 0"
      tone="warning"
      :status-text="`入图门禁已锁定：当前还有 ${blockingCount} 条待决阻断项`"
      :reason-text="`包含校验错误 ${statsByState.ERROR ?? 0} 条、缺失端点 ${statsByState.MISSING_ENDPOINT ?? 0} 条、多口径/库内冲突 ${statsByState.CONFLICT ?? 0} 条`"
      next-step-text="请点击置顶的高亮行打开右侧抽屉核对原文并裁决，或使用工具栏一键批量治理"
      compact
    />

    <!-- Sticky Gate Toolbar -->
    <section class="gate-toolbar kg-card">
      <div class="toolbar-row">
        <!-- 6-State Filter Capsules -->
        <div class="state-filters">
          <button
            type="button"
            class="filter-pill"
            :class="{ active: filterState === '' }"
            @click="filterState = ''"
          >
            全部 <span class="kg-mono">{{ totalRecords }}</span>
          </button>
          <button
            v-for="st in REVIEW_STATE_ORDER"
            :key="st"
            type="button"
            class="filter-pill"
            :class="{ active: filterState === st }"
            :style="{
              '--fg': REVIEW_STATE_META[st].color,
              '--bg': REVIEW_STATE_META[st].bg,
              '--bd': REVIEW_STATE_META[st].border
            }"
            @click="filterState = filterState === st ? '' : st"
          >
            {{ REVIEW_STATE_META[st].symbol }} {{ REVIEW_STATE_META[st].shortLabel }}
            <span class="kg-mono">{{ statsByState[st] ?? 0 }}</span>
          </button>
        </div>

        <!-- View Mode Toggle & Primary Import CTA -->
        <div class="toolbar-right">
          <el-radio-group v-model="viewMode" size="small">
            <el-radio-button value="list">
              <el-icon style="vertical-align: -2px"><List /></el-icon> 列表视图
            </el-radio-button>
            <el-radio-button value="graph">
              <el-icon style="vertical-align: -2px"><Share /></el-icon> G6 图谱视图
            </el-radio-button>
          </el-radio-group>

          <el-tooltip
            :disabled="canImport"
            :content="
              blockingCount > 0
                ? `还有 ${blockingCount} 条错误/缺失端点/冲突未处理，清零后自动解锁幂等入图`
                : '请先执行阶段 2 批量抽取'
            "
          >
            <span>
              <el-button
                type="primary"
                size="default"
                :icon="Upload"
                :disabled="!canImport"
                :loading="importing || isImportingStage"
                @click="handleImportNeo4j"
              >
                🚀 幂等导入 Neo4j
              </el-button>
            </span>
          </el-tooltip>
        </div>
      </div>

      <!-- Second Row: Kind, Search & Batch Actions -->
      <div class="toolbar-row sub">
        <div class="search-controls">
          <el-select v-model="filterKind" size="small" style="width: 112px" placeholder="全部类型">
            <el-option label="实体+关系" value="" />
            <el-option label="仅实体" value="ENTITY" />
            <el-option label="仅关系" value="RELATIONSHIP" />
          </el-select>
          <el-input
            v-model="keyword"
            size="small"
            clearable
            placeholder="搜索名称、标签或冲突说明..."
            style="width: 220px"
            @keyup.enter="loadPreviewList"
            @clear="loadPreviewList"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>
          <el-button size="small" :icon="Refresh" @click="loadPreviewAll">刷新</el-button>
        </div>

        <div class="batch-actions">
          <el-button
            size="small"
            plain
            :loading="batchBusy"
            @click="handleBatchAction('DEDUPLICATE', '一键去重合并')"
          >
            一键去重合并
          </el-button>
          <el-button
            size="small"
            plain
            :loading="batchBusy"
            @click="handleBatchAction('UPDATE_EXISTING', '批量 UPDATE 已有')"
          >
            批量 UPDATE 已有
          </el-button>
          <el-button
            size="small"
            plain
            :loading="batchBusy"
            @click="handleBatchAction('SKIP_EXISTING', '批量 SKIP 已有')"
          >
            批量 SKIP 已有
          </el-button>
          <el-button
            size="small"
            type="danger"
            plain
            :loading="batchBusy"
            @click="handleBatchAction('COMPLETE_MISSING_ENDPOINTS', '一键补全缺失端点')"
          >
            一键补全缺失端点
          </el-button>
          <el-button size="small" type="primary" plain :icon="Plus" @click="createDialogOpen = true">
            手工新增
          </el-button>
        </div>
      </div>
    </section>

    <!-- Main Review Area: List View (default) or G6 Graph View -->
    <section class="review-main kg-card">
      <div v-if="viewMode === 'list'" v-loading="loadingPreview" class="table-wrap">
        <el-table
          :data="sortedRecords"
          height="100%"
          stripe
          row-key="id"
          @row-click="openRecordDrawer"
        >
          <el-table-column label="状态" width="112">
            <template #default="{ row }">
              <span
                class="state-badge"
                :style="{
                  color: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).color,
                  backgroundColor: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).bg,
                  borderColor: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).border,
                  opacity: (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).opacity
                }"
              >
                {{ (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).symbol }}
                {{ (REVIEW_STATE_META[row.reviewState as ReviewState] || REVIEW_STATE_META.READY).label }}
              </span>
            </template>
          </el-table-column>

          <el-table-column label="类别 / 标签" width="160">
            <template #default="{ row }">
              <div class="kind-cell">
                <el-tag size="small" :type="row.kind === 'ENTITY' ? 'primary' : 'info'" effect="plain">
                  {{ row.kind === 'ENTITY' ? '实体' : '关系' }}
                </el-tag>
                <span class="label-code kg-mono">{{ row.label }}</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="核心标识 / 三元组" min-width="220">
            <template #default="{ row }">
              <div v-if="row.kind === 'ENTITY'" class="pk-text">{{ row.primaryKey }}</div>
              <div v-else class="triple-text kg-mono">
                {{ row.sourcePrimaryKey || '?' }} → {{ row.targetPrimaryKey || '?' }}
              </div>
            </template>
          </el-table-column>

          <el-table-column label="冲突 Diff / 关键属性摘要" min-width="280">
            <template #default="{ row }">
              <div v-if="row.reviewState === 'CONFLICT' && extractConflictDiffs(row).length > 0" class="inline-diffs">
                <div
                  v-for="diff in extractConflictDiffs(row)"
                  :key="diff.field"
                  class="diff-pill"
                >
                  <span class="kg-mono df-name">{{ diff.field }}:</span>
                  <span class="df-old">{{ diff.oldValue }}</span>
                  <span class="df-arrow">→</span>
                  <span class="df-new">{{ diff.newValue }}</span>
                </div>
              </div>
              <div v-else-if="row.validationErrors?.length" class="inline-err">
                {{ row.validationErrors[0] }}
              </div>
              <div v-else class="prop-preview">
                {{
                  Object.entries(row.properties || {})
                    .filter(([k]) => !k.startsWith('_'))
                    .slice(0, 3)
                    .map(([k, v]) => `${k}: ${v}`)
                    .join(' · ') || '-'
                }}
              </div>
            </template>
          </el-table-column>

          <el-table-column label="来源" width="90" align="center">
            <template #default="{ row }">
              <span class="src-count kg-mono">{{ row.sourceLocators?.length || row.rawEvidence?.length || 0 }} 处</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="160" fixed="right">
            <template #default="{ row }">
              <div class="row-actions" @click.stop>
                <el-button size="small" type="primary" link @click="openRecordDrawer(row)">
                  核对溯源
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
          :selected-record-id="activeRecord?.id ?? null"
          @select-record="handleGraphSelectRecord"
        />
      </div>
    </section>

    <!-- Right 480px Review Drawer -->
    <RecordReviewDrawer
      v-if="store.activeRunId"
      v-model="drawerOpen"
      :run-id="store.activeRunId"
      :record="activeRecord"
      @updated="loadPreviewAll"
      @complete-missing-endpoint="handleCompleteMissingSingle"
    />

    <!-- Manual Add Candidate Record Dialog -->
    <el-dialog v-model="createDialogOpen" title="➕ 手工新增候选实体或关系" width="480px">
      <el-form label-width="96px" size="default">
        <el-form-item label="记录类型">
          <el-radio-group v-model="newRecordForm.kind">
            <el-radio-button value="ENTITY">实体 (ENTITY)</el-radio-button>
            <el-radio-button value="RELATIONSHIP">关系 (RELATIONSHIP)</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="newRecordForm.kind === 'ENTITY' ? '实体标签' : '关系类型'" required>
          <el-input v-model="newRecordForm.label" placeholder="如 StorageStation / CONNECTS_TO" class="kg-mono" />
        </el-form-item>
        <el-form-item label="业务主键名" required>
          <el-input v-model="newRecordForm.primaryKey" placeholder="如 星海一号磷酸铁锂储能站" />
        </el-form-item>
        <template v-if="newRecordForm.kind === 'RELATIONSHIP'">
          <el-form-item label="起点标签/主键">
            <div style="display: flex; gap: 6px; width: 100%">
              <el-input v-model="newRecordForm.sourceLabel" placeholder="起点 Label" />
              <el-input v-model="newRecordForm.sourcePrimaryKey" placeholder="起点主键" />
            </div>
          </el-form-item>
          <el-form-item label="终点标签/主键">
            <div style="display: flex; gap: 6px; width: 100%">
              <el-input v-model="newRecordForm.targetLabel" placeholder="终点 Label" />
              <el-input v-model="newRecordForm.targetPrimaryKey" placeholder="终点主键" />
            </div>
          </el-form-item>
        </template>
        <el-form-item label="属性 JSON">
          <el-input v-model="newRecordForm.propsJson" type="textarea" :rows="4" class="kg-mono" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="creatingRecord" @click="handleCreateManualRecord">
          确认新增
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.step3-page {
  height: 100%;
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  overflow: hidden;
}

.profile-card {
  flex-shrink: 0;
  overflow: hidden;
}

.profile-header {
  padding: 9px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  cursor: pointer;
  background: #f8fafc;
}

.ph-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.ph-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
  white-space: nowrap;
}

.ph-summary {
  font-size: 12px;
  color: var(--kg-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ph-right {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.profile-body {
  padding: 10px 14px 12px;
  border-top: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.preset-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.preset-lbl {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.preset-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  font-size: 12px;
  color: var(--kg-text-primary);
  cursor: pointer;
  transition: all 0.15s ease;
}

.preset-chip:hover {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.preset-tag {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #eff6ff;
  color: var(--kg-primary);
}

.profile-grid {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 12px;
  align-items: center;
}

.profile-switches {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: flex-start;
}

.snapshot-banner {
  flex-shrink: 0;
  padding: 8px 14px;
  border-radius: 9px;
  background: #ecfdf5;
  border: 1px solid #a7f3d0;
  color: #065f46;
  font-size: 12.5px;
  font-weight: 600;
}

.gate-toolbar {
  flex-shrink: 0;
  padding: 10px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.toolbar-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.toolbar-row.sub {
  padding-top: 8px;
  border-top: 1px solid var(--kg-border);
}

.state-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.filter-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid var(--bd, var(--kg-border));
  background: var(--bg, #ffffff);
  color: var(--fg, var(--kg-text-primary));
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.14s ease;
}

.filter-pill.active {
  box-shadow: 0 0 0 2px var(--fg, var(--kg-primary));
}

.toolbar-right,
.search-controls,
.batch-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.review-main {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.table-wrap,
.graph-wrap {
  flex: 1;
  min-height: 0;
  padding: 8px;
}

.state-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid transparent;
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
}

.kind-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.label-code {
  font-size: 11.5px;
  color: var(--kg-text-secondary);
}

.pk-text {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.triple-text {
  font-size: 12px;
  color: var(--kg-primary);
}

.inline-diffs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.diff-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: 6px;
  background: #fffbeb;
  border: 1px solid #fcd34d;
  font-size: 12px;
}

.df-name {
  color: #92400e;
  font-size: 11px;
}

.df-old {
  color: #b45309;
  text-decoration: line-through;
}

.df-arrow {
  color: #d97706;
  font-weight: 700;
}

.df-new {
  color: #1d4ed8;
  font-weight: 700;
}

.inline-err {
  font-size: 12px;
  color: #dc2626;
}

.prop-preview {
  font-size: 12px;
  color: var(--kg-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.src-count {
  font-size: 11px;
  color: var(--kg-primary);
  background: #eff6ff;
  padding: 2px 6px;
  border-radius: 6px;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}
</style>
