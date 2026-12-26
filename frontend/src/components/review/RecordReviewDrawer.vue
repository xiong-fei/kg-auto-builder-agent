<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Check, Close, Delete, Plus, Document } from '@element-plus/icons-vue'
import { workflowApi } from '@/api/workflow'
import { QUICK_REVIEW_REASONS, REVIEW_STATE_META } from '@/constants/theme'
import { extractConflictDiffs, highlightEvidenceText } from '@/utils/format'
import type { EvidenceChunk, ExtractionRecordVO } from '@/types/kg'

const props = defineProps<{
  modelValue: boolean
  runId: string
  record: ExtractionRecordVO | null
}>()

const emit = defineEmits<{
  'update:modelValue': [val: boolean]
  updated: [record: ExtractionRecordVO]
  completeMissingEndpoint: [record: ExtractionRecordVO]
}>()

interface EditablePropRow {
  key: string
  rawValue: string
  value: string
}

const loadingEvidence = ref(false)
const saving = ref(false)
const evidences = ref<EvidenceChunk[]>([])
const activeEvidenceTab = ref('0')

const editableRows = ref<EditablePropRow[]>([])
const reviewReason = ref('')
const importAction = ref<string>('UPDATE')

const stateMeta = computed(() => {
  const st = props.record?.reviewState || 'READY'
  return REVIEW_STATE_META[st] || REVIEW_STATE_META.READY
})

const conflictDiffs = computed(() => {
  if (!props.record) return []
  return extractConflictDiffs(props.record)
})

const allSnippets = computed(() => {
  const list: string[] = []
  if (props.record?.rawEvidence) {
    list.push(...props.record.rawEvidence)
  }
  if (props.record?.sourceLocators) {
    for (const loc of props.record.sourceLocators) {
      if (loc.snippet) list.push(loc.snippet)
    }
  }
  return list
})

function syncFormFromRecord(rec: ExtractionRecordVO) {
  const entries = Object.entries(rec.properties || {}).filter(([k]) => !k.startsWith('_'))
  editableRows.value = entries.map(([k, v]) => ({
    key: k,
    rawValue: rec.rawValues?.[k] !== undefined ? String(rec.rawValues[k]) : String(v ?? ''),
    value: v === null || v === undefined ? '' : String(v)
  }))
  reviewReason.value = rec.qualityReviewReason || ''
  importAction.value = rec.importAction === 'INSERT' ? 'CREATE' : rec.importAction || 'UPDATE'
}

async function fetchEvidence(rec: ExtractionRecordVO) {
  loadingEvidence.value = true
  evidences.value = []
  activeEvidenceTab.value = '0'
  try {
    const res = await workflowApi.reviewPreviewRecord(props.runId, rec.id, {
      action: 'FETCH_EVIDENCE'
    })
    evidences.value = res.evidences ?? []
  } catch {
    // Fallback to sourceLocators if backend evidence chunk lookup is unavailable
    evidences.value = (rec.sourceLocators || []).map((loc, idx) => ({
      documentId: loc.documentId ?? idx + 1,
      filename: loc.filename || `来源文档 #${idx + 1}`,
      chunkId: loc.chunkId,
      chunkIndex: loc.chunkIndex ?? idx,
      pageStart: loc.pageStart ?? 1,
      lineStart: loc.lineStart ?? 1,
      lineEnd: loc.lineEnd ?? 1,
      content: loc.snippet || rec.rawEvidence?.[idx] || '暂无原文片段',
      snippet: loc.snippet
    }))
  } finally {
    loadingEvidence.value = false
  }
}

watch(
  () => [props.modelValue, props.record?.id],
  ([open]) => {
    if (open && props.record) {
      syncFormFromRecord(props.record)
      void fetchEvidence(props.record)
    }
  },
  { immediate: true }
)

function applyConflictValue(field: string, chosenVal: string) {
  const row = editableRows.value.find((r) => r.key === field)
  if (row) {
    row.value = chosenVal
  } else {
    editableRows.value.push({ key: field, rawValue: chosenVal, value: chosenVal })
  }
  ElMessage.info(`已将属性 ${field} 填入裁决值：${chosenVal}`)
}

function addPropRow() {
  editableRows.value.push({ key: '', rawValue: '', value: '' })
}

function removePropRow(index: number) {
  editableRows.value.splice(index, 1)
}

function buildPropertiesObject(): Record<string, unknown> {
  const obj: Record<string, unknown> = {}
  for (const row of editableRows.value) {
    const k = row.key.trim()
    if (k) {
      obj[k] = row.value
    }
  }
  return obj
}

async function handleAcceptOrUpdate(action: 'ACCEPT' | 'SKIP') {
  if (!props.record) return
  saving.value = true
  try {
    const resolvedProperties = buildPropertiesObject()
    const res = await workflowApi.reviewPreviewRecord(props.runId, props.record.id, {
      action,
      resolvedProperties,
      reviewReason: reviewReason.value.trim() || (action === 'ACCEPT' ? '人工核对原文确认采纳' : '人工复核跳过')
    })
    ElMessage.success(action === 'ACCEPT' ? '已确认裁决并标记就绪' : '已标记跳过此记录')
    emit('updated', res.record)
    emit('update:modelValue', false)
  } catch (err) {
    // Fallback to PATCH if /review does not accept resolvedProperties on older handler
    try {
      const patched = await workflowApi.patchPreviewRecord(props.runId, props.record.id, {
        properties: buildPropertiesObject(),
        importAction: action === 'SKIP' ? 'SKIP' : importAction.value,
        reviewState: action === 'SKIP' ? 'SKIPPED' : 'READY',
        qualityReviewed: true,
        qualityReviewReason: reviewReason.value.trim()
      })
      ElMessage.success(action === 'ACCEPT' ? '已保存修改并标记就绪' : '已标记跳过此记录')
      emit('updated', patched)
      emit('update:modelValue', false)
    } catch {
      ElMessage.error(err instanceof Error ? err.message : '保存核对结果失败')
    }
  } finally {
    saving.value = false
  }
}

async function handleSavePropsOnly() {
  if (!props.record) return
  saving.value = true
  try {
    const patched = await workflowApi.patchPreviewRecord(props.runId, props.record.id, {
      properties: buildPropertiesObject(),
      importAction: importAction.value,
      qualityReviewReason: reviewReason.value.trim()
    })
    ElMessage.success('属性值已保存')
    emit('updated', patched)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    size="480px"
    :title="record ? `🔍 核对详情 · ${record.primaryKey || record.label}` : '核对详情'"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="record" class="drawer-body">
      <!-- Record Header Summary -->
      <div class="rec-summary">
        <div class="rec-badges">
          <span
            class="state-pill"
            :style="{
              color: stateMeta.color,
              backgroundColor: stateMeta.bg,
              borderColor: stateMeta.border
            }"
          >
            {{ stateMeta.symbol }} {{ stateMeta.label }}
          </span>
          <el-tag size="small" effect="plain">{{ record.kind === 'ENTITY' ? '实体' : '关系' }}</el-tag>
          <el-tag size="small" type="info" effect="light">{{ record.label }}</el-tag>
          <el-tag v-if="record.conflictType" size="small" type="warning" effect="light">
            {{ record.conflictType }}
          </el-tag>
        </div>

        <div v-if="record.kind === 'RELATIONSHIP'" class="rel-triple kg-mono">
          ({{ record.sourceLabel }}:{{ record.sourcePrimaryKey }}) —[{{ record.label }}]→ ({{ record.targetLabel }}:{{ record.targetPrimaryKey }})
        </div>

        <div v-if="record.validationErrors && record.validationErrors.length > 0" class="error-list">
          <div v-for="(err, idx) in record.validationErrors" :key="idx" class="err-item">
            ⚠️ {{ err }}
          </div>
        </div>
      </div>

      <!-- Missing Endpoint One-Click Fixer -->
      <div v-if="record.reviewState === 'MISSING_ENDPOINT'" class="missing-card">
        <div class="card-title">🧩 缺失关系端点</div>
        <div class="card-desc">
          当前关系的起点或终点实体在候选池中缺失，无法直接入图。可一键补建缺失端点实体，或跳过此关系。
        </div>
        <el-button
          size="small"
          type="danger"
          plain
          @click="emit('completeMissingEndpoint', record)"
        >
          ✨ 一键补建缺失端点实体
        </el-button>
      </div>

      <!-- Top 2-Column Conflict Diff Verdict Box -->
      <div v-if="record.reviewState === 'CONFLICT' || conflictDiffs.length > 0" class="conflict-box">
        <div class="card-title">⚖️ 多口径 / 库内冲突裁决区</div>
        <div v-for="diff in conflictDiffs" :key="diff.field" class="diff-grid">
          <div class="diff-field kg-mono">{{ diff.field }}</div>
          <div class="diff-cols">
            <div class="diff-side old" @click="applyConflictValue(diff.field, diff.oldValue)">
              <div class="side-lbl">口径 A / 现有值（点击采纳）</div>
              <div class="side-val">{{ diff.oldValue }}</div>
            </div>
            <div class="diff-arrow">→</div>
            <div class="diff-side new" @click="applyConflictValue(diff.field, diff.newValue)">
              <div class="side-lbl">口径 B / 新抽取（点击采纳）</div>
              <div class="side-val">{{ diff.newValue }}</div>
            </div>
          </div>
        </div>

        <div class="verdict-controls">
          <div class="reason-pills">
            <button
              v-for="reason in QUICK_REVIEW_REASONS"
              :key="reason"
              type="button"
              class="reason-pill"
              @click="reviewReason = reason"
            >
              {{ reason }}
            </button>
          </div>
          <el-input
            v-model="reviewReason"
            size="small"
            placeholder="填写核对裁决理由（可点击上方快捷胶囊一键填入）"
          />
          <div class="verdict-actions">
            <el-button
              type="primary"
              size="small"
              :icon="Check"
              :loading="saving"
              @click="handleAcceptOrUpdate('ACCEPT')"
            >
              UPDATE 采纳并标为就绪
            </el-button>
            <el-button
              size="small"
              :icon="Close"
              :loading="saving"
              @click="handleAcceptOrUpdate('SKIP')"
            >
              SKIP 跳过不入图
            </el-button>
          </div>
        </div>
      </div>

      <!-- Property Editor Table (rawValue vs normalized) -->
      <div class="section-card">
        <div class="section-head">
          <span class="card-title" style="margin: 0">📝 属性规范化编辑（rawValue 对照）</span>
          <el-button size="small" text type="primary" :icon="Plus" @click="addPropRow">
            新增属性
          </el-button>
        </div>

        <div class="prop-table">
          <div class="prop-row head">
            <span>属性键</span>
            <span>原始提取 rawValue</span>
            <span>规范化入图值</span>
            <span />
          </div>
          <div v-for="(row, idx) in editableRows" :key="idx" class="prop-row">
            <el-input v-model="row.key" size="small" placeholder="属性名" class="kg-mono" />
            <div class="raw-cell" :title="row.rawValue">{{ row.rawValue || '-' }}</div>
            <el-input v-model="row.value" size="small" placeholder="入图值" />
            <el-button
              size="small"
              text
              type="danger"
              :icon="Delete"
              @click="removePropRow(idx)"
            />
          </div>
        </div>

        <div class="save-bar">
          <el-select v-model="importAction" size="small" style="width: 130px">
            <el-option label="UPDATE 合并更新" value="UPDATE" />
            <el-option label="CREATE 仅新建" value="CREATE" />
            <el-option label="SKIP 跳过入图" value="SKIP" />
          </el-select>
          <div class="save-btns">
            <el-button size="small" :loading="saving" @click="handleSavePropsOnly">
              仅保存属性
            </el-button>
            <el-button
              size="small"
              type="primary"
              :loading="saving"
              @click="handleAcceptOrUpdate('ACCEPT')"
            >
              确认无误 · 标记就绪
            </el-button>
          </div>
        </div>
      </div>

      <!-- Source Evidence Traceability Card (Fluorescent Yellow Highlight + Multi-doc Tabs) -->
      <div class="section-card">
        <div class="section-head">
          <span class="card-title" style="margin: 0">
            <el-icon style="vertical-align: -2px; margin-right: 4px"><Document /></el-icon>
            原文溯源高亮定位卡
          </span>
          <span class="ev-count">{{ evidences.length }} 处原文依据</span>
        </div>

        <div v-if="loadingEvidence" class="ev-loading">正在拉取精准页/行原文切片...</div>

        <template v-else-if="evidences.length > 0">
          <el-tabs v-model="activeEvidenceTab" type="card" class="ev-tabs">
            <el-tab-pane
              v-for="(ev, idx) in evidences"
              :key="idx"
              :label="`文档 ${idx + 1} · ${ev.filename?.slice(0, 12) || '切片'}`"
              :name="String(idx)"
            >
              <div class="ev-anchor-bar">
                <span class="ev-filename">{{ ev.filename }}</span>
                <span class="anchor-capsule kg-mono">
                  #{{ ev.chunkIndex ?? idx }} · P{{ ev.pageStart ?? 1 }} · L{{ ev.lineStart ?? 1 }}-L{{ ev.lineEnd ?? ev.lineStart ?? 1 }}
                </span>
              </div>
              <div
                class="ev-content"
                v-html="highlightEvidenceText(ev.content, (ev.quote || ev.snippet) ? ([ev.quote, ev.snippet].filter(Boolean) as string[]) : allSnippets)"
              />
            </el-tab-pane>
          </el-tabs>
        </template>

        <el-empty v-else description="该记录未附带原文定位切片" :image-size="48" />
      </div>
    </div>
  </el-drawer>
</template>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.rec-summary {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
}

.rec-badges {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.state-pill {
  font-size: 12px;
  font-weight: 700;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.rel-triple {
  font-size: 12px;
  color: var(--kg-primary);
  background: #eff6ff;
  padding: 6px 8px;
  border-radius: 6px;
  word-break: break-all;
}

.error-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.err-item {
  font-size: 12px;
  color: #b91c1c;
  background: #fef2f2;
  border: 1px solid #fecaca;
  border-radius: 6px;
  padding: 6px 8px;
  line-height: 1.45;
}

.missing-card {
  padding: 12px;
  border-radius: 10px;
  background: #fef2f2;
  border: 1px dashed #dc2626;
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

.conflict-box {
  padding: 12px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fcd34d;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.card-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.card-desc {
  font-size: 12px;
  color: #7f1d1d;
  line-height: 1.5;
}

.diff-grid {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.diff-field {
  font-size: 11px;
  font-weight: 700;
  color: #92400e;
}

.diff-cols {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 8px;
}

.diff-side {
  padding: 8px 10px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid #fde68a;
  cursor: pointer;
  transition: all 0.15s ease;
}

.diff-side:hover {
  border-color: var(--kg-primary);
  box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.12);
}

.diff-side.new {
  border-color: #93c5fd;
  background: #eff6ff;
}

.side-lbl {
  font-size: 10px;
  color: var(--kg-text-muted);
}

.side-val {
  margin-top: 3px;
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.diff-arrow {
  color: #d97706;
  font-weight: 700;
}

.verdict-controls {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.reason-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.reason-pill {
  border: 1px solid #fcd34d;
  background: #ffffff;
  color: #92400e;
  border-radius: 999px;
  font-size: 11px;
  padding: 2px 8px;
  cursor: pointer;
}

.reason-pill:hover {
  background: #fef3c7;
}

.verdict-actions {
  display: flex;
  gap: 8px;
}

.section-card {
  padding: 12px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.prop-table {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.prop-row {
  display: grid;
  grid-template-columns: 105px 110px 1fr 28px;
  gap: 6px;
  align-items: center;
}

.prop-row.head {
  font-size: 11px;
  font-weight: 600;
  color: var(--kg-text-muted);
  padding-bottom: 4px;
  border-bottom: 1px solid var(--kg-border);
}

.raw-cell {
  font-size: 11px;
  color: var(--kg-text-muted);
  background: #f8fafc;
  padding: 4px 6px;
  border-radius: 5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.save-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--kg-border);
}

.save-btns {
  display: flex;
  gap: 6px;
}

.ev-count {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.ev-loading {
  font-size: 12px;
  color: var(--kg-text-muted);
  padding: 12px 0;
  text-align: center;
}

.ev-anchor-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.ev-filename {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.anchor-capsule {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  flex-shrink: 0;
}

.ev-content {
  font-size: 12.5px;
  line-height: 1.7;
  color: #1e293b;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 8px;
  padding: 10px 12px;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 240px;
  overflow-y: auto;
}
</style>
