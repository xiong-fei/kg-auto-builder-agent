<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowDown,
  ArrowUp,
  Check,
  Close,
  Delete,
  Plus,
  Right,
  Setting,
  Warning
} from '@element-plus/icons-vue'
import { workflowApi } from '@/api/workflow'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import {
  getEntityColor,
  getEntityDisplayName,
  getPropertyDisplayName,
  getRelationDisplayName
} from '@/constants/theme'
import { cleanMarkdownText } from '@/utils/format'
import SchemaGraphCanvas, {
  type SchemaSelection
} from '@/components/graph/SchemaGraphCanvas.vue'
import StatusBanner from '@/components/common/StatusBanner.vue'
import type {
  ApplySchemaMode,
  EntityTypeDef,
  KgSchema,
  RelationTypeDef,
  SchemaIssue
} from '@/types/kg'

const store = useWorkbenchStore()

const draftSchema = ref<KgSchema>({ entityTypes: [], relationTypes: [] })
const selection = ref<SchemaSelection | null>(null)
const editorOpen = ref(false)
const showAdvanced = ref(false)
const applyMode = ref<ApplySchemaMode>('MERGE')

const errors = ref<SchemaIssue[]>([])
const warnings = ref<SchemaIssue[]>([])
const pendingCursor = ref(0)

const dirty = ref(false)
const approving = ref(false)
let autoSaveTimer: number | null = null

function cloneSchema(src?: KgSchema | null): KgSchema {
  if (!src) return { entityTypes: [], relationTypes: [] }
  return JSON.parse(JSON.stringify(src)) as KgSchema
}

function isCommonsensePending(item: EntityTypeDef | RelationTypeDef): boolean {
  return Boolean((item.inferredByCommonsense || item.grounded === false) && !item.userConfirmed)
}

function pruneIssuesForSchema() {
  const entityLabels = new Set(draftSchema.value.entityTypes.map((e) => e.label))
  const relTypes = new Set(draftSchema.value.relationTypes.map((r) => r.type))
  const isAlive = (issue: SchemaIssue) => {
    if (issue.targetType === 'GLOBAL') return true
    if (issue.targetType === 'RELATION' || issue.relationType) {
      const key = issue.relationType || issue.targetKey || ''
      return !key || relTypes.has(key)
    }
    const key = issue.label || issue.targetKey || ''
    return !key || entityLabels.has(key)
  }
  errors.value = errors.value.filter(isAlive)
  warnings.value = warnings.value.filter(isAlive)
}

watch(
  () => store.activeRunId,
  () => {
    dirty.value = false
    selection.value = null
    editorOpen.value = false
    pendingCursor.value = 0
    errors.value = []
    warnings.value = [...(store.activeRun?.schemaWarnings ?? [])]
    pruneIssuesForSchema()
  }
)

watch(
  () => store.activeSchema,
  (incoming) => {
    if (incoming && !dirty.value) {
      draftSchema.value = cloneSchema(incoming)
      pruneIssuesForSchema()
    }
  },
  { immediate: true, deep: true }
)

watch(
  () => store.activeRun?.schemaWarnings,
  (list) => {
    if (!dirty.value) {
      warnings.value = [...(list ?? [])]
      pruneIssuesForSchema()
    }
  },
  { immediate: true }
)

const isAnalyzing = computed(() => store.activeRun?.status === 'ANALYZING_SCHEMA')

const errorKeySet = computed(() => {
  const set = new Set<string>()
  for (const e of errors.value) {
    if (e.targetType === 'RELATION' || e.relationType) {
      set.add(`RELATION:${e.relationType || e.targetKey || ''}`)
    } else if (e.label || e.targetKey) {
      set.add(`ENTITY:${e.label || e.targetKey || ''}`)
    }
  }
  return set
})

const warningKeySet = computed(() => {
  const set = new Set<string>()
  for (const w of warnings.value) {
    if (w.targetType === 'RELATION' || w.relationType) {
      set.add(`RELATION:${w.relationType || w.targetKey || ''}`)
    } else if (w.label || w.targetKey) {
      set.add(`ENTITY:${w.label || w.targetKey || ''}`)
    }
  }
  return set
})

interface PendingItem {
  kind: 'ENTITY' | 'RELATION'
  key: string
  severity: 'ERROR' | 'WARNING'
  message: string
}

const pendingItems = computed<PendingItem[]>(() => {
  const list: PendingItem[] = []
  const seen = new Set<string>()
  const entityLabels = new Set(draftSchema.value.entityTypes.map((e) => e.label))
  const relTypes = new Set(draftSchema.value.relationTypes.map((r) => r.type))

  for (const e of errors.value) {
    const isRel = e.targetType === 'RELATION' || Boolean(e.relationType)
    const key = isRel ? e.relationType || e.targetKey || '' : e.label || e.targetKey || ''
    if (!key) continue
    if (isRel ? !relTypes.has(key) : !entityLabels.has(key)) continue
    const k = `${isRel ? 'RELATION' : 'ENTITY'}:${key}`
    seen.add(k)
    list.push({
      kind: isRel ? 'RELATION' : 'ENTITY',
      key,
      severity: 'ERROR',
      message: e.message
    })
  }

  for (const ent of draftSchema.value.entityTypes) {
    if (isCommonsensePending(ent)) {
      const k = `ENTITY:${ent.label}`
      if (!seen.has(k)) {
        seen.add(k)
        list.push({
          kind: 'ENTITY',
          key: ent.label,
          severity: 'WARNING',
          message: `「${getEntityDisplayName(ent.label, draftSchema.value)}」为 AI 结合常识补充的概念，请确认是否保留`
        })
      }
    }
  }

  for (const rel of draftSchema.value.relationTypes) {
    if (isCommonsensePending(rel)) {
      const k = `RELATION:${rel.type}`
      if (!seen.has(k)) {
        seen.add(k)
        list.push({
          kind: 'RELATION',
          key: rel.type,
          severity: 'WARNING',
          message: `「${getRelationDisplayName(rel.type, draftSchema.value)}」为 AI 补充的关系，请确认是否保留`
        })
      }
    }
  }

  for (const w of warnings.value) {
    const isRel = w.targetType === 'RELATION' || Boolean(w.relationType)
    const key = isRel ? w.relationType || w.targetKey || '' : w.label || w.targetKey || ''
    if (!key) continue
    if (isRel ? !relTypes.has(key) : !entityLabels.has(key)) continue
    const k = `${isRel ? 'RELATION' : 'ENTITY'}:${key}`
    if (!seen.has(k)) {
      seen.add(k)
      list.push({
        kind: isRel ? 'RELATION' : 'ENTITY',
        key,
        severity: 'WARNING',
        message: w.message
      })
    }
  }

  return list
})

const selectedEntity = computed<EntityTypeDef | null>(() => {
  if (selection.value?.kind !== 'ENTITY') return null
  return draftSchema.value.entityTypes.find((e) => e.label === selection.value?.key) ?? null
})

const selectedRelation = computed<RelationTypeDef | null>(() => {
  if (selection.value?.kind !== 'RELATION') return null
  return draftSchema.value.relationTypes.find((r) => r.type === selection.value?.key) ?? null
})

const isSelectedCommonsensePending = computed(() => {
  const item = selectedEntity.value || selectedRelation.value
  return Boolean(item && isCommonsensePending(item))
})

const topGuidance = computed(() => {
  if (isAnalyzing.value) {
    return '正在阅读文档并梳理核心概念与关系结构，稍候自动呈现在下方画布中。'
  }
  if (!store.activeRun && draftSchema.value.entityTypes.length === 0) {
    return '请先在「导入文档」选择业务文档并开始分析，系统会自动生成概念结构图。'
  }
  if (pendingItems.value.length > 0) {
    return `已提炼 ${draftSchema.value.entityTypes.length} 类核心概念与 ${draftSchema.value.relationTypes.length} 种关系，其中 ${pendingItems.value.length} 项建议先核对再进入抽取。`
  }
  return `已提炼 ${draftSchema.value.entityTypes.length} 类核心概念与 ${draftSchema.value.relationTypes.length} 种关系，点击画布中任意概念或连线即可微调细节。`
})

function openSelection(sel: SchemaSelection | null) {
  selection.value = sel
  showAdvanced.value = false
  editorOpen.value = Boolean(sel)
}

async function persistAndRevalidateDraft() {
  if (autoSaveTimer !== null) {
    window.clearTimeout(autoSaveTimer)
    autoSaveTimer = null
  }
  pruneIssuesForSchema()
  if (!store.activeRunId) {
    dirty.value = false
    return
  }
  try {
    await workflowApi.saveSchemaDraft(store.activeRunId, draftSchema.value)
    const res = await workflowApi.validateSchema(store.activeRunId)
    errors.value = res.errors ?? []
    warnings.value = res.warnings ?? []
    pruneIssuesForSchema()
    dirty.value = false
    await store.refreshRun(store.activeRunId, true)
  } catch {
    // Keep local pruned state; next save/confirm will retry backend sync
  }
}

function scheduleAutoSave() {
  dirty.value = true
  pruneIssuesForSchema()
  if (!store.activeRunId) return
  if (autoSaveTimer !== null) window.clearTimeout(autoSaveTimer)
  autoSaveTimer = window.setTimeout(() => {
    if (dirty.value && store.activeRunId) {
      void persistAndRevalidateDraft()
    }
  }, 1000)
}

onBeforeUnmount(() => {
  if (autoSaveTimer !== null) window.clearTimeout(autoSaveTimer)
})

function addEntity() {
  const idx = draftSchema.value.entityTypes.length + 1
  const baseName = `CustomConcept${idx}`
  draftSchema.value.entityTypes.push({
    label: baseName,
    displayName: `新概念 ${idx}`,
    primaryKey: 'name',
    description: '',
    properties: [{ name: 'name', type: 'STRING', required: true, description: '唯一名称' }],
    grounded: true,
    inferredByCommonsense: false,
    userConfirmed: true
  })
  openSelection({ kind: 'ENTITY', key: baseName })
  scheduleAutoSave()
}

function addRelation() {
  const firstLabel = draftSchema.value.entityTypes[0]?.label || 'Entity'
  const secondLabel = draftSchema.value.entityTypes[1]?.label || firstLabel
  const idx = draftSchema.value.relationTypes.length + 1
  const relName = `RELATES_TO_${idx}`
  draftSchema.value.relationTypes.push({
    type: relName,
    displayName: `关联关系 ${idx}`,
    sourceLabel: firstLabel,
    targetLabel: secondLabel,
    description: '',
    properties: [],
    grounded: true,
    inferredByCommonsense: false,
    userConfirmed: true
  })
  openSelection({ kind: 'RELATION', key: relName })
  scheduleAutoSave()
}

async function deleteSelectedEntity() {
  if (!selectedEntity.value) return
  const lbl = selectedEntity.value.label
  const cnName = getEntityDisplayName(lbl, draftSchema.value)
  draftSchema.value.entityTypes = draftSchema.value.entityTypes.filter((e) => e.label !== lbl)
  draftSchema.value.relationTypes = draftSchema.value.relationTypes.filter(
    (r) => r.sourceLabel !== lbl && r.targetLabel !== lbl
  )
  selection.value = null
  editorOpen.value = false
  pendingCursor.value = 0
  dirty.value = true
  pruneIssuesForSchema()
  await persistAndRevalidateDraft()
  ElMessage.success(`已移除概念「${cnName}」`)
}

async function deleteSelectedRelation() {
  if (!selectedRelation.value) return
  const relType = selectedRelation.value.type
  const cnName = getRelationDisplayName(relType, draftSchema.value)
  draftSchema.value.relationTypes = draftSchema.value.relationTypes.filter((r) => r.type !== relType)
  selection.value = null
  editorOpen.value = false
  pendingCursor.value = 0
  dirty.value = true
  pruneIssuesForSchema()
  await persistAndRevalidateDraft()
  ElMessage.success(`已移除关系「${cnName}」`)
}

async function confirmKeepCommonsense() {
  if (selectedEntity.value) {
    selectedEntity.value.userConfirmed = true
    selectedEntity.value.grounded = true
    selectedEntity.value.inferredByCommonsense = false
    if (selectedEntity.value.displayName) {
      selectedEntity.value.displayName = selectedEntity.value.displayName
        .replace(/（常识补全）|\(常识补全\)/g, '')
        .trim()
    }
  } else if (selectedRelation.value) {
    selectedRelation.value.userConfirmed = true
    selectedRelation.value.grounded = true
    selectedRelation.value.inferredByCommonsense = false
  }
  dirty.value = true
  pendingCursor.value = 0
  await persistAndRevalidateDraft()
  ElMessage.success('已确认保留这项概念')
}

function addPropertyToSelected() {
  const target = selectedEntity.value || selectedRelation.value
  if (!target) return
  if (!target.properties) target.properties = []
  target.properties.push({
    name: `field_${target.properties.length + 1}`,
    type: 'STRING',
    required: false,
    description: ''
  })
  scheduleAutoSave()
}

function removePropertyFromSelected(idx: number) {
  const target = selectedEntity.value || selectedRelation.value
  if (!target?.properties) return
  target.properties.splice(idx, 1)
  scheduleAutoSave()
}

function jumpNextPending() {
  if (pendingItems.value.length === 0) {
    ElMessage.success('当前概念结构全部通过检查，没有待处理项')
    return
  }
  const item = pendingItems.value[pendingCursor.value % pendingItems.value.length]
  pendingCursor.value = (pendingCursor.value + 1) % pendingItems.value.length
  openSelection({ kind: item.kind, key: item.key })
  ElMessage({
    type: item.severity === 'ERROR' ? 'error' : 'warning',
    message: item.message
  })
}

function handleApplyModeSelect(mode: ApplySchemaMode) {
  applyMode.value = mode
  ElMessage.info(
    mode === 'MERGE'
      ? '已设为安全增量合并（保留已有图谱数据）'
      : '已设为清空覆盖模式（确认结构时会再次弹窗确认）'
  )
}

async function handleConfirmAndExtract() {
  if (!store.activeRunId) {
    if (store.hasBuiltGraph) {
      store.setStep(3)
      return
    }
    ElMessage.warning('请先在「导入文档」步骤开始分析文档')
    return
  }

  if (applyMode.value === 'REPLACE') {
    try {
      await ElMessageBox.confirm(
        '清空覆盖模式会重置当前项目的既有结构与旧图谱数据，是否确认继续？',
        '确认清空覆盖',
        {
          type: 'warning',
          confirmButtonText: '确认覆盖',
          cancelButtonText: '取消',
          confirmButtonClass: 'el-button--danger'
        }
      )
    } catch {
      return
    }
  }

  approving.value = true
  try {
    if (autoSaveTimer !== null) {
      window.clearTimeout(autoSaveTimer)
      autoSaveTimer = null
    }
    // 1. Save draft automatically if modified
    if (dirty.value) {
      await workflowApi.saveSchemaDraft(store.activeRunId, draftSchema.value)
      dirty.value = false
    }

    // 2. Validate automatically
    const valRes = await workflowApi.validateSchema(store.activeRunId)
    errors.value = valRes.errors ?? []
    warnings.value = valRes.warnings ?? []
    if (!valRes.valid) {
      ElMessage.error(`结构校验未通过，发现 ${errors.value.length} 处必填项问题，已为您定位`)
      jumpNextPending()
      return
    }

    // 3. Approve schema
    await workflowApi.approveSchema(store.activeRunId, applyMode.value)

    // 4. Trigger extraction if run is waiting for schema approval
    const currentStatus = store.activeRun?.status
    if (currentStatus === 'WAITING_SCHEMA_APPROVAL' || currentStatus === 'DRAFT') {
      await workflowApi.startExtract(store.activeRunId, false)
      store.connectRunStream(store.activeRunId)
    }

    await store.refreshRun(store.activeRunId, true)
    await store.refreshMetrics()
    ElMessage.success('结构已确认，正在进入数据抽取与核对')
    store.setStep(3)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '确认结构失败')
  } finally {
    approving.value = false
  }
}

function handleEntityLabelChange(oldVal: string, newVal: string) {
  if (selection.value?.kind === 'ENTITY' && selection.value.key === oldVal) {
    selection.value = { kind: 'ENTITY', key: newVal }
  }
  scheduleAutoSave()
}

function handleRelTypeChange(oldVal: string, newVal: string) {
  if (selection.value?.kind === 'RELATION' && selection.value.key === oldVal) {
    selection.value = { kind: 'RELATION', key: newVal }
  }
  scheduleAutoSave()
}
</script>

<template>
  <div class="step2-page">
    <!-- Clean Single-Line Header + 2 Core Actions -->
    <div class="step2-header">
      <div class="header-left">
        <button
          type="button"
          class="pending-pill"
          :class="{
            err: errors.length > 0,
            warn: errors.length === 0 && pendingItems.length > 0,
            ok: pendingItems.length === 0
          }"
          @click="jumpNextPending"
        >
          <el-icon v-if="pendingItems.length > 0"><Warning /></el-icon>
          <el-icon v-else><Check /></el-icon>
          <span v-if="pendingItems.length > 0">待处理 {{ pendingItems.length }} 项</span>
          <span v-else>结构校验正常</span>
        </button>

        <span class="guide-text">{{ topGuidance }}</span>
      </div>

      <div class="header-right">
        <el-dropdown trigger="click" @command="(cmd: ApplySchemaMode) => handleApplyModeSelect(cmd)">
          <el-button size="default" :icon="Setting" title="写入方式设置">
            {{ applyMode === 'MERGE' ? '增量合并' : '清空覆盖' }}
            <el-icon style="margin-left: 4px"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="MERGE">
                <div class="mode-opt">
                  <strong>增量合并（默认）</strong>
                  <span>保留已有图谱，仅补充新结构与数据</span>
                </div>
              </el-dropdown-item>
              <el-dropdown-item command="REPLACE" divided>
                <div class="mode-opt danger">
                  <strong>清空覆盖</strong>
                  <span>覆盖当前项目旧结构，适合重新建图</span>
                </div>
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>

        <el-button
          type="primary"
          size="default"
          :loading="approving"
          :disabled="isAnalyzing || draftSchema.entityTypes.length === 0"
          @click="handleConfirmAndExtract"
        >
          <span>确认结构，开始抽取</span>
          <el-icon style="margin-left: 5px"><Right /></el-icon>
        </el-button>
      </div>
    </div>

    <!-- Empty Run Guidance -->
    <StatusBanner
      v-if="!store.activeRun && draftSchema.entityTypes.length === 0"
      tone="info"
      message="当前项目还没有分析结果，请先在「导入文档」选择文档并开始分析。"
      action-label="前往导入文档"
      compact
      @action="store.setStep(1)"
    />

    <!-- Full-Bleed Layout: Left 220px Chinese Directory + Wide Centered G6 Canvas -->
    <div class="studio-body">
      <aside class="catalog-col kg-card">
        <div class="catalog-section">
          <div class="sec-head">
            <span>核心概念（{{ draftSchema.entityTypes.length }}）</span>
            <el-button size="small" text type="primary" :icon="Plus" @click="addEntity">
              新增
            </el-button>
          </div>
          <div class="item-scroll">
            <button
              v-for="ent in draftSchema.entityTypes"
              :key="ent.label"
              type="button"
              class="catalog-item"
              :class="{ active: selection?.kind === 'ENTITY' && selection.key === ent.label }"
              @click="openSelection({ kind: 'ENTITY', key: ent.label })"
            >
              <span class="cat-dot" :style="{ backgroundColor: getEntityColor(ent.label) }" />
              <span class="cat-name">{{ getEntityDisplayName(ent.label, draftSchema) }}</span>
              <span
                v-if="errorKeySet.has(`ENTITY:${ent.label}`)"
                class="cat-badge err"
                title="存在校验错误"
              >
                !
              </span>
              <span
                v-else-if="isCommonsensePending(ent) || warningKeySet.has(`ENTITY:${ent.label}`)"
                class="cat-badge warn"
                title="待人工确认"
              >
                待确认
              </span>
            </button>
          </div>
        </div>

        <div class="catalog-section">
          <div class="sec-head">
            <span>关系类型（{{ draftSchema.relationTypes.length }}）</span>
            <el-button size="small" text type="primary" :icon="Plus" @click="addRelation">
              新增
            </el-button>
          </div>
          <div class="item-scroll">
            <button
              v-for="rel in draftSchema.relationTypes"
              :key="`${rel.sourceLabel}-${rel.type}-${rel.targetLabel}`"
              type="button"
              class="catalog-item rel-item"
              :class="{ active: selection?.kind === 'RELATION' && selection.key === rel.type }"
              @click="openSelection({ kind: 'RELATION', key: rel.type })"
            >
              <div class="rel-text">
                <span class="cat-name">{{ getRelationDisplayName(rel.type, draftSchema) }}</span>
                <span class="rel-endpoints">
                  {{ getEntityDisplayName(rel.sourceLabel, draftSchema) }} →
                  {{ getEntityDisplayName(rel.targetLabel, draftSchema) }}
                </span>
              </div>
              <span
                v-if="errorKeySet.has(`RELATION:${rel.type}`)"
                class="cat-badge err"
              >
                !
              </span>
              <span
                v-else-if="isCommonsensePending(rel) || warningKeySet.has(`RELATION:${rel.type}`)"
                class="cat-badge warn"
              >
                待确认
              </span>
            </button>
          </div>
        </div>
      </aside>

      <!-- Wide Full-Bleed Canvas -->
      <section class="canvas-col">
        <SchemaGraphCanvas
          :schema="draftSchema"
          :selected="selection"
          :error-keys="errorKeySet"
          :warning-keys="warningKeySet"
          @select="openSelection"
        />

        <!-- Slide-in 360px Editor Overlay Drawer (Default Collapsed so Canvas Shines) -->
        <transition name="slide-panel">
          <aside v-if="editorOpen && (selectedEntity || selectedRelation)" class="editor-panel kg-card">
            <template v-if="selectedEntity">
              <div class="editor-head">
                <div class="editor-title-wrap">
                  <span
                    class="head-dot"
                    :style="{ backgroundColor: getEntityColor(selectedEntity.label) }"
                  />
                  <span class="editor-title">
                    {{ getEntityDisplayName(selectedEntity.label, draftSchema) }}
                  </span>
                </div>
                <div class="editor-head-acts">
                  <el-button
                    size="small"
                    text
                    type="danger"
                    :icon="Delete"
                    title="移除该概念"
                    @click="deleteSelectedEntity"
                  />
                  <el-button
                    size="small"
                    text
                    :icon="Close"
                    title="收起编辑面板"
                    @click="editorOpen = false"
                  />
                </div>
              </div>

              <div class="editor-scroll">
                <!-- Soft Amber Commonsense Confirm Card -->
                <div v-if="isSelectedCommonsensePending" class="commonsense-card">
                  <div class="cs-text">
                    这项概念由 AI 结合园区常识补充，原文未直接提到，是否保留？
                  </div>
                  <div v-if="selectedEntity.evidenceNote" class="cs-note">
                    {{ selectedEntity.evidenceNote }}
                  </div>
                  <div class="cs-actions">
                    <el-button size="small" type="warning" @click="confirmKeepCommonsense">
                      保留这项
                    </el-button>
                    <el-button size="small" plain @click="deleteSelectedEntity">
                      移除
                    </el-button>
                  </div>
                </div>

                <!-- First-Screen Human-Friendly Fields -->
                <el-form label-position="top" size="default" class="clean-form">
                  <el-form-item label="中文名称">
                    <el-input
                      v-model="selectedEntity.displayName"
                      placeholder="输入简洁易懂的中文概念名"
                      @input="scheduleAutoSave"
                    />
                  </el-form-item>

                  <el-form-item label="概念说明">
                    <el-input
                      v-model="selectedEntity.description"
                      type="textarea"
                      :rows="2"
                      placeholder="说明这类对象涵盖哪些业务内容"
                      @input="scheduleAutoSave"
                    />
                  </el-form-item>
                </el-form>

                <!-- Properties -->
                <div class="sub-block">
                  <div class="sub-head">
                    <span>包含属性（{{ selectedEntity.properties.length }}）</span>
                    <el-button size="small" text type="primary" :icon="Plus" @click="addPropertyToSelected">
                      添加属性
                    </el-button>
                  </div>
                  <div class="prop-list">
                    <div
                      v-for="(prop, idx) in selectedEntity.properties"
                      :key="idx"
                      class="prop-row"
                    >
                      <el-input
                        v-model="prop.name"
                        size="small"
                        :placeholder="getPropertyDisplayName(prop.name)"
                        @input="scheduleAutoSave"
                      />
                      <el-select v-model="prop.type" size="small" style="width: 78px" @change="scheduleAutoSave">
                        <el-option label="文本" value="STRING" />
                        <el-option label="数值" value="NUMBER" />
                        <el-option label="布尔" value="BOOLEAN" />
                        <el-option label="日期" value="DATE" />
                      </el-select>
                      <el-checkbox v-model="prop.required" @change="scheduleAutoSave">必填</el-checkbox>
                      <el-button
                        size="small"
                        text
                        type="danger"
                        :icon="Delete"
                        @click="removePropertyFromSelected(idx)"
                      />
                    </div>
                  </div>
                </div>

                <!-- Source Evidence -->
                <div class="sub-block">
                  <div class="sub-head">
                    <span>原文出处（{{ selectedEntity.evidences?.length ?? 0 }}）</span>
                  </div>
                  <div
                    v-for="(ev, idx) in selectedEntity.evidences || []"
                    :key="idx"
                    class="ev-card"
                  >
                    <div class="ev-meta">
                      {{ ev.filename || '来源文档' }} · 第 {{ ev.pageStart ?? 1 }} 页 第 {{ ev.lineStart ?? 1 }} 行
                    </div>
                    <div class="ev-body">{{ cleanMarkdownText(ev.snippet) }}</div>
                  </div>
                  <div v-if="!selectedEntity.evidences?.length" class="ev-empty">
                    {{
                      selectedEntity.evidenceNote ||
                      '已从已选文档中的核心业务描述自动提炼归类。'
                    }}
                  </div>
                </div>

                <!-- Collapsible Advanced Code Identifiers -->
                <div class="adv-block">
                  <button
                    type="button"
                    class="adv-toggle"
                    @click="showAdvanced = !showAdvanced"
                  >
                    <span>高级字段标识</span>
                    <el-icon>
                      <ArrowUp v-if="showAdvanced" />
                      <ArrowDown v-else />
                    </el-icon>
                  </button>
                  <div v-if="showAdvanced" class="adv-body">
                    <el-form label-position="top" size="small">
                      <el-form-item label="英文标识 (Label)">
                        <el-input
                          :model-value="selectedEntity.label"
                          class="kg-mono"
                          @update:model-value="(val: string) => { const old = selectedEntity!.label; selectedEntity!.label = val; handleEntityLabelChange(old, val) }"
                        />
                      </el-form-item>
                      <el-form-item label="唯一主键字段 (PrimaryKey)">
                        <el-select
                          v-model="selectedEntity.primaryKey"
                          filterable
                          allow-create
                          style="width: 100%"
                          @change="scheduleAutoSave"
                        >
                          <el-option
                            v-for="p in selectedEntity.properties"
                            :key="p.name"
                            :label="`${getPropertyDisplayName(p.name)} (${p.name})`"
                            :value="p.name"
                          />
                        </el-select>
                      </el-form-item>
                    </el-form>
                  </div>
                </div>
              </div>
            </template>

            <template v-else-if="selectedRelation">
              <div class="editor-head">
                <div class="editor-title-wrap">
                  <span class="editor-title">
                    {{ getRelationDisplayName(selectedRelation.type, draftSchema) }}
                  </span>
                </div>
                <div class="editor-head-acts">
                  <el-button
                    size="small"
                    text
                    type="danger"
                    :icon="Delete"
                    title="移除该关系"
                    @click="deleteSelectedRelation"
                  />
                  <el-button
                    size="small"
                    text
                    :icon="Close"
                    title="收起编辑面板"
                    @click="editorOpen = false"
                  />
                </div>
              </div>

              <div class="editor-scroll">
                <div v-if="isSelectedCommonsensePending" class="commonsense-card">
                  <div class="cs-text">
                    这项关系由 AI 结合园区常识补充，原文未直接提到，是否保留？
                  </div>
                  <div class="cs-actions">
                    <el-button size="small" type="warning" @click="confirmKeepCommonsense">
                      保留这项
                    </el-button>
                    <el-button size="small" plain @click="deleteSelectedRelation">
                      移除
                    </el-button>
                  </div>
                </div>

                <el-form label-position="top" size="default" class="clean-form">
                  <el-form-item label="关系名称">
                    <el-input
                      v-model="selectedRelation.displayName"
                      placeholder="如：接入、负责运维、触发预案"
                      @input="scheduleAutoSave"
                    />
                  </el-form-item>

                  <div class="endpoint-grid">
                    <el-form-item label="起点概念">
                      <el-select v-model="selectedRelation.sourceLabel" style="width: 100%" @change="scheduleAutoSave">
                        <el-option
                          v-for="e in draftSchema.entityTypes"
                          :key="e.label"
                          :label="getEntityDisplayName(e.label, draftSchema)"
                          :value="e.label"
                        />
                      </el-select>
                    </el-form-item>
                    <el-form-item label="终点概念">
                      <el-select v-model="selectedRelation.targetLabel" style="width: 100%" @change="scheduleAutoSave">
                        <el-option
                          v-for="e in draftSchema.entityTypes"
                          :key="e.label"
                          :label="getEntityDisplayName(e.label, draftSchema)"
                          :value="e.label"
                        />
                      </el-select>
                    </el-form-item>
                  </div>

                  <el-form-item label="关系说明">
                    <el-input
                      v-model="selectedRelation.description"
                      type="textarea"
                      :rows="2"
                      @input="scheduleAutoSave"
                    />
                  </el-form-item>
                </el-form>

                <div class="sub-block">
                  <div class="sub-head">
                    <span>关系属性（{{ selectedRelation.properties?.length ?? 0 }}）</span>
                    <el-button size="small" text type="primary" :icon="Plus" @click="addPropertyToSelected">
                      添加属性
                    </el-button>
                  </div>
                  <div class="prop-list">
                    <div
                      v-for="(prop, idx) in selectedRelation.properties || []"
                      :key="idx"
                      class="prop-row"
                    >
                      <el-input v-model="prop.name" size="small" @input="scheduleAutoSave" />
                      <el-select v-model="prop.type" size="small" style="width: 78px" @change="scheduleAutoSave">
                        <el-option label="文本" value="STRING" />
                        <el-option label="数值" value="NUMBER" />
                        <el-option label="布尔" value="BOOLEAN" />
                      </el-select>
                      <el-checkbox v-model="prop.required" @change="scheduleAutoSave">必填</el-checkbox>
                      <el-button
                        size="small"
                        text
                        type="danger"
                        :icon="Delete"
                        @click="removePropertyFromSelected(idx)"
                      />
                    </div>
                  </div>
                </div>

                <!-- Collapsible Advanced Code Identifiers -->
                <div class="adv-block">
                  <button
                    type="button"
                    class="adv-toggle"
                    @click="showAdvanced = !showAdvanced"
                  >
                    <span>高级字段标识</span>
                    <el-icon>
                      <ArrowUp v-if="showAdvanced" />
                      <ArrowDown v-else />
                    </el-icon>
                  </button>
                  <div v-if="showAdvanced" class="adv-body">
                    <el-form label-position="top" size="small">
                      <el-form-item label="关系英文类型 (UPPER_SNAKE)">
                        <el-input
                          :model-value="selectedRelation.type"
                          class="kg-mono"
                          @update:model-value="(val: string) => { const old = selectedRelation!.type; selectedRelation!.type = val; handleRelTypeChange(old, val) }"
                        />
                      </el-form-item>
                    </el-form>
                  </div>
                </div>
              </div>
            </template>
          </aside>
        </transition>
      </section>
    </div>
  </div>
</template>

<style scoped>
.step2-page {
  height: 100%;
  padding: 12px 20px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow: hidden;
}

.step2-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-shrink: 0;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.pending-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  flex-shrink: 0;
  transition: all 0.15s ease;
}

.pending-pill.ok {
  border-color: #bbf7d0;
  background: #ecfdf5;
  color: #047857;
}

.pending-pill.warn {
  border-color: #fcd34d;
  background: #fffbeb;
  color: #b45309;
}

.pending-pill.err {
  border-color: #fca5a5;
  background: #fef2f2;
  color: #b91c1c;
}

.guide-text {
  font-size: 13px;
  color: var(--kg-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.mode-opt {
  display: flex;
  flex-direction: column;
  gap: 2px;
  line-height: 1.35;
}

.mode-opt strong {
  font-size: 12.5px;
  color: var(--kg-text-primary);
}

.mode-opt span {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.mode-opt.danger strong {
  color: #dc2626;
}

.studio-body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 220px 1fr;
  gap: 12px;
}

/* Left 220px Chinese Concept Catalog */
.catalog-col {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: 10px;
  gap: 12px;
}

.catalog-section {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sec-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
  padding: 0 4px;
}

.item-scroll {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.catalog-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 8px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  cursor: pointer;
  text-align: left;
  transition: all 0.14s ease;
  font-family: inherit;
}

.catalog-item:hover {
  background: #f8fafc;
}

.catalog-item.active {
  background: var(--kg-primary-soft);
  border-color: #bfdbfe;
}

.cat-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  flex-shrink: 0;
}

.cat-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
}

.rel-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.rel-endpoints {
  font-size: 11px;
  color: var(--kg-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cat-badge {
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 999px;
  flex-shrink: 0;
}

.cat-badge.warn {
  background: #fef3c7;
  color: #b45309;
}

.cat-badge.err {
  background: #fee2e2;
  color: #dc2626;
}

/* Center Canvas + Overlay 360px Editor Panel */
.canvas-col {
  position: relative;
  min-width: 0;
  min-height: 0;
  height: 100%;
}

.editor-panel {
  position: absolute;
  top: 12px;
  right: 12px;
  bottom: 12px;
  width: 360px;
  z-index: 30;
  background: #ffffff;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.14);
}

.editor-head {
  height: 48px;
  padding: 0 14px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.editor-title-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.head-dot {
  width: 9px;
  height: 9px;
  border-radius: 999px;
  flex-shrink: 0;
}

.editor-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.editor-head-acts {
  display: flex;
  align-items: center;
  gap: 2px;
}

.editor-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.commonsense-card {
  padding: 12px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cs-text {
  font-size: 12.5px;
  font-weight: 600;
  color: #92400e;
  line-height: 1.5;
}

.cs-note {
  font-size: 12px;
  color: #a16207;
  line-height: 1.5;
}

.cs-actions {
  display: flex;
  gap: 8px;
}

.clean-form :deep(.el-form-item) {
  margin-bottom: 12px;
}

.endpoint-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.sub-block {
  border-top: 1px solid var(--kg-border);
  padding-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.sub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.prop-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.prop-row {
  display: grid;
  grid-template-columns: 1fr 78px auto 26px;
  gap: 6px;
  align-items: center;
}

.ev-card {
  padding: 9px 10px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.ev-meta {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.ev-body {
  font-size: 12px;
  color: var(--kg-text-primary);
  line-height: 1.55;
}

.ev-empty {
  font-size: 12px;
  color: var(--kg-text-muted);
  line-height: 1.5;
}

.adv-block {
  border-top: 1px solid var(--kg-border);
  padding-top: 10px;
}

.adv-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border: none;
  background: transparent;
  padding: 4px 0;
  font-size: 12px;
  color: var(--kg-text-muted);
  cursor: pointer;
}

.adv-toggle:hover {
  color: var(--kg-primary);
}

.adv-body {
  margin-top: 10px;
  padding: 10px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
}

.slide-panel-enter-active,
.slide-panel-leave-active {
  transition: transform 0.18s ease, opacity 0.18s ease;
}

.slide-panel-enter-from,
.slide-panel-leave-to {
  transform: translateX(20px);
  opacity: 0;
}
</style>
