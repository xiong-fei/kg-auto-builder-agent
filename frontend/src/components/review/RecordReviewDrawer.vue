<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Check, Close, Delete, Plus, Document } from '@element-plus/icons-vue'
import { workflowApi } from '@/api/workflow'
import {
  formatConflictType,
  getEntityDisplayName,
  getPropertyDisplayName,
  getRelationDisplayName,
  QUICK_REVIEW_REASONS,
  REVIEW_STATE_META
} from '@/constants/theme'
import { extractConflictDiffs, highlightEvidenceText } from '@/utils/format'
import type { EvidenceChunk, ExtractionRecordVO, KgSchema } from '@/types/kg'

const props = defineProps<{
  modelValue: boolean
  runId: string
  record: ExtractionRecordVO | null
  schema?: KgSchema | null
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

const conflictLabel = computed(() => formatConflictType(props.record?.conflictType))

const recordTypeLabel = computed(() => {
  if (!props.record) return ''
  return props.record.kind === 'ENTITY'
    ? getEntityDisplayName(props.record.label, props.schema)
    : getRelationDisplayName(props.record.label, props.schema)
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
      if (loc.quote) list.push(loc.quote)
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
    evidences.value = (rec.sourceLocators || []).map((loc, idx) => ({
      documentId: loc.documentId ?? idx + 1,
      filename: loc.filename || `来源文档 #${idx + 1}`,
      chunkId: loc.chunkId,
      chunkIndex: loc.chunkIndex ?? idx,
      pageStart: loc.pageStart ?? 1,
      lineStart: loc.lineStart ?? 1,
      lineEnd: loc.lineEnd ?? 1,
      content: loc.snippet || rec.rawEvidence?.[idx] || '暂无原文片段',
      quote: loc.quote,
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
  ElMessage.info(`已选择「${getPropertyDisplayName(field)}」的值：${chosenVal}`)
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
      reviewReason:
        reviewReason.value.trim() ||
        (action === 'ACCEPT' ? '核对原文后确认采用' : '人工复核跳过')
    })
    ElMessage.success(action === 'ACCEPT' ? '已确认并标记为就绪' : '已跳过该条目')
    emit('updated', res.record)
    emit('update:modelValue', false)
  } catch (err) {
    try {
      const patched = await workflowApi.patchPreviewRecord(props.runId, props.record.id, {
        properties: buildPropertiesObject(),
        importAction: action === 'SKIP' ? 'SKIP' : importAction.value,
        reviewState: action === 'SKIP' ? 'SKIPPED' : 'READY',
        qualityReviewed: true,
        qualityReviewReason: reviewReason.value.trim()
      })
      ElMessage.success(action === 'ACCEPT' ? '已保存并标记为就绪' : '已跳过该条目')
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
    ElMessage.success('属性值已更新')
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
    size="500px"
    :title="record ? `数据核对 · ${record.primaryKey || recordTypeLabel}` : '数据核对'"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="record" class="drawer-body">
      <!-- Summary -->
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
            {{ stateMeta.label }}
          </span>
          <el-tag size="small" effect="plain">
            {{ record.kind === 'ENTITY' ? '对象' : '关系' }} · {{ recordTypeLabel }}
          </el-tag>
          <el-tag v-if="conflictLabel" size="small" type="warning" effect="light">
            {{ conflictLabel }}
          </el-tag>
        </div>

        <div v-if="record.kind === 'RELATIONSHIP'" class="rel-triple">
          <span>{{ record.sourcePrimaryKey || '缺失起点' }}</span>
          <span class="rel-verb">— {{ recordTypeLabel }} →</span>
          <span>{{ record.targetPrimaryKey || '缺失终点' }}</span>
        </div>

        <div v-if="record.validationErrors && record.validationErrors.length > 0" class="error-list">
          <div v-for="(err, idx) in record.validationErrors" :key="idx" class="err-item">
            {{ err }}
          </div>
        </div>
      </div>

      <!-- Missing Endpoint -->
      <div v-if="record.reviewState === 'MISSING_ENDPOINT'" class="missing-card">
        <div class="card-title">缺少关联对象</div>
        <div class="card-desc">
          这条关系的起点或终点对象不在当前候选列表中，补全对应对象后即可正常写入图谱。
        </div>
        <el-button
          size="small"
          type="primary"
          @click="emit('completeMissingEndpoint', record)"
        >
          一键补全缺失对象
        </el-button>
      </div>

      <!-- Conflict Compare Box -->
      <div v-if="record.reviewState === 'CONFLICT' || conflictDiffs.length > 0" class="conflict-box">
        <div class="card-title">口径差异对比</div>
        <div v-for="diff in conflictDiffs" :key="diff.field" class="diff-grid">
          <div class="diff-field">{{ getPropertyDisplayName(diff.field) }}</div>
          <div class="diff-cols">
            <button
              type="button"
              class="diff-side"
              @click="applyConflictValue(diff.field, diff.oldValue)"
            >
              <span class="side-lbl">原值 · {{ diff.oldSource || '文档 A' }}</span>
              <span class="side-val">{{ diff.oldValue }}</span>
            </button>
            <button
              type="button"
              class="diff-side new"
              @click="applyConflictValue(diff.field, diff.newValue)"
            >
              <span class="side-lbl">新值 · {{ diff.newSource || '文档 B' }}</span>
              <span class="side-val">{{ diff.newValue }}</span>
            </button>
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
            placeholder="填写裁决说明（可选）"
          />
          <div class="verdict-actions">
            <el-button
              type="primary"
              size="small"
              :icon="Check"
              :loading="saving"
              @click="handleAcceptOrUpdate('ACCEPT')"
            >
              采用当前值并标记就绪
            </el-button>
            <el-button
              size="small"
              :icon="Close"
              :loading="saving"
              @click="handleAcceptOrUpdate('SKIP')"
            >
              跳过不写入
            </el-button>
          </div>
        </div>
      </div>

      <!-- Property Editor -->
      <div class="section-card">
        <div class="section-head">
          <span class="card-title" style="margin: 0">属性详情</span>
          <el-button size="small" text type="primary" :icon="Plus" @click="addPropRow">
            添加属性
          </el-button>
        </div>

        <div class="prop-table">
          <div class="prop-row head">
            <span>属性</span>
            <span>入图取值</span>
            <span />
          </div>
          <div v-for="(row, idx) in editableRows" :key="idx" class="prop-row">
            <div class="prop-key-cell">
              <span class="prop-cn">{{ getPropertyDisplayName(row.key) }}</span>
              <el-input
                v-if="!row.key"
                v-model="row.key"
                size="small"
                placeholder="属性名"
              />
            </div>
            <el-input v-model="row.value" size="small" placeholder="输入取值" />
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
          <el-select v-model="importAction" size="small" style="width: 124px">
            <el-option label="合并更新" value="UPDATE" />
            <el-option label="新建写入" value="CREATE" />
            <el-option label="跳过不写入" value="SKIP" />
          </el-select>
          <div class="save-btns">
            <el-button size="small" :loading="saving" @click="handleSavePropsOnly">
              仅保存
            </el-button>
            <el-button
              size="small"
              type="primary"
              :loading="saving"
              @click="handleAcceptOrUpdate('ACCEPT')"
            >
              确认无误
            </el-button>
          </div>
        </div>
      </div>

      <!-- Evidence Traceability -->
      <div class="section-card">
        <div class="section-head">
          <span class="card-title" style="margin: 0; display: inline-flex; align-items: center; gap: 5px">
            <el-icon><Document /></el-icon>
            <span>原文摘录</span>
          </span>
          <span class="ev-count">{{ evidences.length }} 处出处</span>
        </div>

        <div v-if="loadingEvidence" class="ev-loading">正在加载原文出处...</div>

        <template v-else-if="evidences.length > 0">
          <el-tabs v-model="activeEvidenceTab" type="card" class="ev-tabs">
            <el-tab-pane
              v-for="(ev, idx) in evidences"
              :key="idx"
              :label="`来源 ${idx + 1}`"
              :name="String(idx)"
            >
              <div class="ev-anchor-bar">
                <span class="ev-filename">{{ ev.filename }}</span>
                <span class="anchor-capsule">
                  第 {{ ev.pageStart ?? 1 }} 页 · 第 {{ ev.lineStart ?? 1 }}-{{ ev.lineEnd ?? ev.lineStart ?? 1 }} 行
                </span>
              </div>
              <div
                class="ev-content"
                v-html="
                  highlightEvidenceText(
                    ev.content,
                    ev.quote || ev.snippet
                      ? ([ev.quote, ev.snippet].filter(Boolean) as string[])
                      : allSnippets,
                    true
                  )
                "
              />
            </el-tab-pane>
          </el-tabs>
        </template>

        <el-empty v-else description="暂无原文定位片段" :image-size="48" />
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
  font-weight: 600;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.rel-triple {
  font-size: 13px;
  font-weight: 500;
  color: var(--kg-text-primary);
  background: #ffffff;
  border: 1px solid var(--kg-border);
  padding: 8px 10px;
  border-radius: 8px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.rel-verb {
  color: var(--kg-primary);
  font-weight: 600;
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
  line-height: 1.5;
}

.missing-card {
  padding: 12px 14px;
  border-radius: 10px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

.conflict-box {
  padding: 12px 14px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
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
  font-size: 12.5px;
  color: #7f1d1d;
  line-height: 1.55;
}

.diff-grid {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.diff-field {
  font-size: 12px;
  font-weight: 600;
  color: #92400e;
}

.diff-cols {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.diff-side {
  text-align: left;
  padding: 9px 11px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid #fde68a;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
  transition: all 0.15s ease;
  font-family: inherit;
}

.diff-side:hover {
  border-color: var(--kg-primary);
}

.diff-side.new {
  border-color: #93c5fd;
  background: #eff6ff;
}

.side-lbl {
  font-size: 11px;
  color: var(--kg-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.side-val {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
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
  padding: 2px 9px;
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
  padding: 12px 14px;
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
  grid-template-columns: 118px 1fr 28px;
  gap: 8px;
  align-items: center;
}

.prop-row.head {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--kg-text-muted);
  padding-bottom: 4px;
  border-bottom: 1px solid var(--kg-border);
}

.prop-cn {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
  font-weight: 500;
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
  font-size: 11.5px;
  color: var(--kg-text-muted);
}

.ev-loading {
  font-size: 12.5px;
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
  padding: 2px 8px;
  border-radius: 999px;
  background: #f1f5f9;
  color: var(--kg-text-secondary);
  flex-shrink: 0;
}

.ev-content {
  font-size: 12.5px;
  line-height: 1.75;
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
