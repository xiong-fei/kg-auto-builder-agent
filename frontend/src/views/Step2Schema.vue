<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Check, Delete, Plus, Warning, Refresh } from '@element-plus/icons-vue'
import { workflowApi } from '@/api/workflow'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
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
const applyMode = ref<ApplySchemaMode>('MERGE')

const errors = ref<SchemaIssue[]>([])
const warnings = ref<SchemaIssue[]>([])
const issueCursor = ref(0)

const dirty = ref(false)
const saving = ref(false)
const validating = ref(false)
const approving = ref(false)

function cloneSchema(src?: KgSchema | null): KgSchema {
  if (!src) return { entityTypes: [], relationTypes: [] }
  return JSON.parse(JSON.stringify(src)) as KgSchema
}

watch(
  () => store.activeRun?.schemaDraft,
  (incoming) => {
    if (incoming && !dirty.value) {
      draftSchema.value = cloneSchema(incoming)
      if (!selection.value && draftSchema.value.entityTypes.length > 0) {
        selection.value = { kind: 'ENTITY', key: draftSchema.value.entityTypes[0].label }
      }
    }
  },
  { immediate: true, deep: true }
)

watch(
  () => store.activeRun?.schemaWarnings,
  (list) => {
    if (list && list.length > 0 && warnings.value.length === 0) {
      warnings.value = [...list]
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

const selectedEntity = computed<EntityTypeDef | null>(() => {
  if (selection.value?.kind !== 'ENTITY') return null
  return draftSchema.value.entityTypes.find((e) => e.label === selection.value?.key) ?? null
})

const selectedRelation = computed<RelationTypeDef | null>(() => {
  if (selection.value?.kind !== 'RELATION') return null
  return draftSchema.value.relationTypes.find((r) => r.type === selection.value?.key) ?? null
})

const allIssues = computed(() => [
  ...errors.value.map((e) => ({ ...e, severity: 'ERROR' as const })),
  ...warnings.value.map((w) => ({ ...w, severity: 'WARNING' as const }))
])

const isSelectedUngrounded = computed(() => {
  const item = selectedEntity.value || selectedRelation.value
  return Boolean(item && item.grounded === false && !item.userConfirmed)
})

function markDirty() {
  dirty.value = true
}

function addEntity() {
  const baseName = `NewEntity${draftSchema.value.entityTypes.length + 1}`
  draftSchema.value.entityTypes.push({
    label: baseName,
    displayName: '新实体类型',
    primaryKey: 'name',
    description: '',
    properties: [{ name: 'name', type: 'STRING', required: true, description: '唯一标准名称' }],
    grounded: true,
    userConfirmed: true
  })
  selection.value = { kind: 'ENTITY', key: baseName }
  markDirty()
}

function addRelation() {
  const firstLabel = draftSchema.value.entityTypes[0]?.label || 'Entity'
  const secondLabel = draftSchema.value.entityTypes[1]?.label || firstLabel
  const relName = `RELATES_TO_${draftSchema.value.relationTypes.length + 1}`
  draftSchema.value.relationTypes.push({
    type: relName,
    displayName: '关联关系',
    sourceLabel: firstLabel,
    targetLabel: secondLabel,
    description: '',
    properties: [],
    grounded: true,
    userConfirmed: true
  })
  selection.value = { kind: 'RELATION', key: relName }
  markDirty()
}

function deleteSelectedEntity() {
  if (!selectedEntity.value) return
  const lbl = selectedEntity.value.label
  draftSchema.value.entityTypes = draftSchema.value.entityTypes.filter((e) => e.label !== lbl)
  selection.value =
    draftSchema.value.entityTypes.length > 0
      ? { kind: 'ENTITY', key: draftSchema.value.entityTypes[0].label }
      : null
  markDirty()
}

function deleteSelectedRelation() {
  if (!selectedRelation.value) return
  const relType = selectedRelation.value.type
  draftSchema.value.relationTypes = draftSchema.value.relationTypes.filter((r) => r.type !== relType)
  selection.value =
    draftSchema.value.relationTypes.length > 0
      ? { kind: 'RELATION', key: draftSchema.value.relationTypes[0].type }
      : null
  markDirty()
}

async function confirmKeepUngrounded() {
  if (selectedEntity.value) {
    selectedEntity.value.userConfirmed = true
    selectedEntity.value.grounded = true
  } else if (selectedRelation.value) {
    selectedRelation.value.userConfirmed = true
    selectedRelation.value.grounded = true
  }
  markDirty()
  // P2-2: 人工确认后立即保存并触发校验，同步刷新顶部红/黄角标
  if (store.activeRunId) {
    await handleValidateDraft()
  } else {
    ElMessage.success('已人工确认保留此类型')
  }
}

function addPropertyToSelected() {
  const target = selectedEntity.value || selectedRelation.value
  if (!target) return
  if (!target.properties) target.properties = []
  target.properties.push({
    name: `prop_${target.properties.length + 1}`,
    type: 'STRING',
    required: false,
    description: ''
  })
  markDirty()
}

function removePropertyFromSelected(idx: number) {
  const target = selectedEntity.value || selectedRelation.value
  if (!target?.properties) return
  target.properties.splice(idx, 1)
  markDirty()
}

function jumpNextIssue() {
  if (allIssues.value.length === 0) {
    ElMessage.success('当前 Schema 草稿无校验报错或警告！')
    return
  }
  const issue = allIssues.value[issueCursor.value % allIssues.value.length]
  issueCursor.value = (issueCursor.value + 1) % allIssues.value.length

  if (issue.targetType === 'RELATION' || issue.relationType) {
    const key = issue.relationType || issue.targetKey || ''
    if (key) selection.value = { kind: 'RELATION', key }
  } else {
    const key = issue.label || issue.targetKey || ''
    if (key) selection.value = { kind: 'ENTITY', key }
  }
  ElMessage({
    type: issue.severity === 'ERROR' ? 'error' : 'warning',
    message: `[${issue.severity}] ${issue.message}`
  })
}

async function handleSaveDraft(): Promise<boolean> {
  if (!store.activeRunId) return false
  saving.value = true
  try {
    await workflowApi.saveSchemaDraft(store.activeRunId, draftSchema.value)
    dirty.value = false
    await store.refreshRun(store.activeRunId, true)
    return true
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存 Schema 草稿失败')
    return false
  } finally {
    saving.value = false
  }
}

async function handleValidateDraft(): Promise<boolean> {
  if (!store.activeRunId) return false
  if (dirty.value) {
    const ok = await handleSaveDraft()
    if (!ok) return false
  }
  validating.value = true
  try {
    const res = await workflowApi.validateSchema(store.activeRunId)
    errors.value = res.errors ?? []
    warnings.value = res.warnings ?? []
    await store.refreshRun(store.activeRunId, true)
    if (res.valid) {
      ElMessage.success(
        warnings.value.length > 0
          ? `Schema 校验通过（含 ${warnings.value.length} 条提示警告）`
          : 'Schema 校验全部通过，可以发布到 Neo4j！'
      )
    } else {
      ElMessage.error(`校验未通过：发现 ${errors.value.length} 处阻断错误，请点击「校验问题定位」逐项修正`)
    }
    return res.valid
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '校验 Schema 失败')
    return false
  } finally {
    validating.value = false
  }
}

async function handleApproveAndPublish() {
  if (!store.activeRunId) {
    ElMessage.warning('请先在 Step 1 启动自动建模任务')
    return
  }

  if (applyMode.value === 'REPLACE') {
    try {
      await ElMessageBox.confirm(
        '你选择了「REPLACE 清空覆盖」模式，发布新 Schema 时将覆盖该项目原有本体约束，可能影响旧图谱数据。确认继续吗？',
        'REPLACE 模式二次确认',
        {
          type: 'warning',
          confirmButtonText: '确认覆盖发布',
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
    // 1. Save draft if edited
    if (dirty.value) {
      const saved = await handleSaveDraft()
      if (!saved) return
    }
    // 2. Always validate right before approve to satisfy backend draftVersion == validatedVersion guardrail
    const valid = await handleValidateDraft()
    if (!valid) return

    // 3. Approve & publish constraints to Neo4j
    const approveRes = await workflowApi.approveSchema(store.activeRunId, applyMode.value)
    await store.refreshRun(store.activeRunId, true)
    await store.refreshMetrics()
    ElMessage.success(
      `Schema v${approveRes.schemaVersion} 已发布至 Neo4j（新建 ${approveRes.neo4jConstraintsCreated} 条唯一约束），即将进入 Step 3 批量抽取！`
    )
    store.setStep(3)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '发布 Schema 失败')
  } finally {
    approving.value = false
  }
}

function handleEntityLabelChange(oldVal: string, newVal: string) {
  if (selection.value?.kind === 'ENTITY' && selection.value.key === oldVal) {
    selection.value = { kind: 'ENTITY', key: newVal }
  }
  markDirty()
}

function handleRelTypeChange(oldVal: string, newVal: string) {
  if (selection.value?.kind === 'RELATION' && selection.value.key === oldVal) {
    selection.value = { kind: 'RELATION', key: newVal }
  }
  markDirty()
}
</script>

<template>
  <div class="step2-page">
    <!-- Top Action Bar -->
    <div class="top-bar kg-card">
      <div class="top-left">
        <el-button
          size="small"
          :type="errors.length > 0 ? 'danger' : warnings.length > 0 ? 'warning' : 'default'"
          plain
          :icon="Warning"
          @click="jumpNextIssue"
        >
          校验问题定位
          <span class="issue-counts kg-mono">
            红 {{ errors.length }} / 黄 {{ warnings.length }}
          </span>
        </el-button>

        <el-button size="small" :loading="saving" :disabled="!dirty" @click="handleSaveDraft">
          保存草稿 {{ dirty ? '*' : '' }}
        </el-button>
        <el-button size="small" :loading="validating" @click="handleValidateDraft">
          执行校验
        </el-button>
        <el-button
          v-if="store.activeRunId"
          size="small"
          text
          :icon="Refresh"
          @click="store.refreshRun(store.activeRunId)"
        >
          同步状态
        </el-button>
      </div>

      <div class="top-right">
        <el-radio-group v-model="applyMode" size="small">
          <el-radio-button value="MERGE">MERGE 增量合并</el-radio-button>
          <el-radio-button value="REPLACE">REPLACE 清空覆盖</el-radio-button>
        </el-radio-group>

        <el-button
          type="primary"
          size="default"
          :icon="Check"
          :loading="approving"
          :disabled="isAnalyzing || draftSchema.entityTypes.length === 0"
          @click="handleApproveAndPublish"
        >
          确认并发布 Schema 到 Neo4j
        </el-button>
      </div>
    </div>

    <!-- Analyzing Banner -->
    <StatusBanner
      v-if="isAnalyzing"
      tone="info"
      status-text="SchemaDiscoveryAgent 正在分析文档并归纳知识本体..."
      reason-text="正在阅读定位切片、抽取核心实体与主键，并在右侧实时推送 SSE 思维流"
      next-step-text="稍候数秒自动挂起至断点 1 审批台，请勿关闭页面"
      compact
    />

    <!-- Empty Run Hint -->
    <StatusBanner
      v-else-if="!store.activeRun"
      tone="warning"
      status-text="尚未启动构建任务"
      reason-text="当前项目还没有活跃的自动建模 Run"
      next-step-text="请先回到 Step 1 接入文档并点击「🚀 启动自动建模 Agent」"
      action-label="返回 Step 1"
      compact
      @action="store.setStep(1)"
    />

    <!-- 3-Column Linked Studio -->
    <div class="studio-grid">
      <!-- Left 240px: Entity & Relation List -->
      <aside class="list-col kg-card">
        <div class="list-section">
          <div class="sec-head">
            <span>🔷 实体类型 ({{ draftSchema.entityTypes.length }})</span>
            <el-button size="small" text type="primary" :icon="Plus" @click="addEntity">
              新增
            </el-button>
          </div>
          <div class="item-scroll">
            <div
              v-for="ent in draftSchema.entityTypes"
              :key="ent.label"
              class="type-item"
              :class="{ active: selection?.kind === 'ENTITY' && selection.key === ent.label }"
              @click="selection = { kind: 'ENTITY', key: ent.label }"
            >
              <div class="item-main">
                <div class="item-name">{{ ent.displayName || ent.label }}</div>
                <div class="item-code kg-mono">{{ ent.label }} · PK:{{ ent.primaryKey }}</div>
              </div>
              <div class="item-badges">
                <span v-if="errorKeySet.has(`ENTITY:${ent.label}`)" class="dot-badge err">!</span>
                <span
                  v-else-if="(ent.grounded === false && !ent.userConfirmed) || warningKeySet.has(`ENTITY:${ent.label}`)"
                  class="dot-badge warn"
                >
                  ?
                </span>
              </div>
            </div>
          </div>
        </div>

        <div class="list-section">
          <div class="sec-head">
            <span>🔗 关系类型 ({{ draftSchema.relationTypes.length }})</span>
            <el-button size="small" text type="primary" :icon="Plus" @click="addRelation">
              新增
            </el-button>
          </div>
          <div class="item-scroll">
            <div
              v-for="rel in draftSchema.relationTypes"
              :key="`${rel.sourceLabel}-${rel.type}-${rel.targetLabel}`"
              class="type-item"
              :class="{ active: selection?.kind === 'RELATION' && selection.key === rel.type }"
              @click="selection = { kind: 'RELATION', key: rel.type }"
            >
              <div class="item-main">
                <div class="item-name">{{ rel.displayName || rel.type }}</div>
                <div class="item-code kg-mono">{{ rel.sourceLabel }} → {{ rel.targetLabel }}</div>
              </div>
              <div class="item-badges">
                <span v-if="errorKeySet.has(`RELATION:${rel.type}`)" class="dot-badge err">!</span>
                <span
                  v-else-if="(rel.grounded === false && !rel.userConfirmed) || warningKeySet.has(`RELATION:${rel.type}`)"
                  class="dot-badge warn"
                >
                  ?
                </span>
              </div>
            </div>
          </div>
        </div>
      </aside>

      <!-- Center flex-1: G6 v5 Schema Canvas -->
      <section class="canvas-col">
        <SchemaGraphCanvas
          :schema="draftSchema"
          :selected="selection"
          :error-keys="errorKeySet"
          :warning-keys="warningKeySet"
          @select="selection = $event"
        />
      </section>

      <!-- Right 380px: Structure, Property Editor & Evidence Card -->
      <aside class="editor-col kg-card">
        <template v-if="selectedEntity">
          <div class="editor-head">
            <div>
              <div class="editor-title">🔷 实体结构编辑</div>
              <div class="editor-sub kg-mono">{{ selectedEntity.label }}</div>
            </div>
            <el-button
              size="small"
              type="danger"
              plain
              :icon="Delete"
              @click="deleteSelectedEntity"
            >
              删除实体
            </el-button>
          </div>

          <!-- Ungrounded 3-element warning -->
          <div v-if="isSelectedUngrounded" class="ungrounded-box">
            <div class="ug-line"><strong>📍 当前状态：</strong>该实体类型缺少原文依据锚点</div>
            <div class="ug-line"><strong>🔍 原因：</strong>由 Agent 泛化推测生成，未在选中文档中命中明确实例</div>
            <div class="ug-line"><strong>🧭 下一步：</strong>请核实业务需要后点击「确认保留」或直接删除</div>
            <div class="ug-actions">
              <el-button size="small" type="warning" @click="confirmKeepUngrounded">
                确认保留
              </el-button>
              <el-button size="small" type="danger" plain @click="deleteSelectedEntity">
                删除此类型
              </el-button>
            </div>
          </div>

          <el-form label-position="top" size="small" class="editor-form">
            <div class="form-row-2">
              <el-form-item label="实体英文标签 (Label)">
                <el-input
                  :model-value="selectedEntity.label"
                  class="kg-mono"
                  @update:model-value="(val: string) => { const old = selectedEntity!.label; selectedEntity!.label = val; handleEntityLabelChange(old, val) }"
                />
              </el-form-item>
              <el-form-item label="中文显示名">
                <el-input v-model="selectedEntity.displayName" @input="markDirty" />
              </el-form-item>
            </div>

            <el-form-item label="业务唯一主键 (Neo4j Unique Constraint)">
              <el-select
                v-model="selectedEntity.primaryKey"
                filterable
                allow-create
                style="width: 100%"
                @change="markDirty"
              >
                <el-option
                  v-for="p in selectedEntity.properties"
                  :key="p.name"
                  :label="`${p.name} (${p.type})`"
                  :value="p.name"
                />
              </el-select>
            </el-form-item>

            <el-form-item label="业务说明">
              <el-input
                v-model="selectedEntity.description"
                type="textarea"
                :rows="2"
                @input="markDirty"
              />
            </el-form-item>
          </el-form>

          <!-- Inline Properties Table -->
          <div class="props-section">
            <div class="sec-head">
              <span>属性定义 ({{ selectedEntity.properties.length }})</span>
              <el-button size="small" text type="primary" :icon="Plus" @click="addPropertyToSelected">
                加属性
              </el-button>
            </div>
            <div class="prop-list">
              <div
                v-for="(prop, idx) in selectedEntity.properties"
                :key="idx"
                class="prop-edit-row"
              >
                <el-input
                  v-model="prop.name"
                  size="small"
                  placeholder="属性名"
                  class="kg-mono"
                  @input="markDirty"
                />
                <el-select v-model="prop.type" size="small" style="width: 92px" @change="markDirty">
                  <el-option label="STRING" value="STRING" />
                  <el-option label="NUMBER" value="NUMBER" />
                  <el-option label="BOOLEAN" value="BOOLEAN" />
                  <el-option label="DATE" value="DATE" />
                </el-select>
                <el-checkbox v-model="prop.required" @change="markDirty">必填</el-checkbox>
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

          <!-- Source Evidences -->
          <div class="evidence-section">
            <div class="sec-head">
              <span>📑 原文依据卡片 ({{ selectedEntity.evidences?.length ?? 0 }})</span>
            </div>
            <div
              v-for="(ev, idx) in selectedEntity.evidences || []"
              :key="idx"
              class="ev-mini-card"
            >
              <div class="ev-mini-meta kg-mono">
                {{ ev.filename || '来源文档' }} · P{{ ev.pageStart ?? 1 }} · L{{ ev.lineStart ?? 1 }}
              </div>
              <div class="ev-mini-text">{{ ev.snippet }}</div>
            </div>
            <div v-if="!selectedEntity.evidences?.length" class="ev-empty">
              已由文档高频术语自动归类（点击上方发布时将写入 Neo4j 唯一性约束）
            </div>
          </div>
        </template>

        <template v-else-if="selectedRelation">
          <div class="editor-head">
            <div>
              <div class="editor-title">🔗 关系约束编辑</div>
              <div class="editor-sub kg-mono">{{ selectedRelation.type }}</div>
            </div>
            <el-button
              size="small"
              type="danger"
              plain
              :icon="Delete"
              @click="deleteSelectedRelation"
            >
              删除关系
            </el-button>
          </div>

          <div v-if="isSelectedUngrounded" class="ungrounded-box">
            <div class="ug-line"><strong>📍 当前状态：</strong>该关系类型缺少原文依据</div>
            <div class="ug-line"><strong>🔍 原因：</strong>文档中尚未出现该关系的直接语义例证</div>
            <div class="ug-line"><strong>🧭 下一步：</strong>确认是否保留此关系定义，或删除以精简本体</div>
            <div class="ug-actions">
              <el-button size="small" type="warning" @click="confirmKeepUngrounded">
                确认保留
              </el-button>
              <el-button size="small" type="danger" plain @click="deleteSelectedRelation">
                删除此类型
              </el-button>
            </div>
          </div>

          <el-form label-position="top" size="small" class="editor-form">
            <div class="form-row-2">
              <el-form-item label="关系类型 (UPPER_SNAKE)">
                <el-input
                  :model-value="selectedRelation.type"
                  class="kg-mono"
                  @update:model-value="(val: string) => { const old = selectedRelation!.type; selectedRelation!.type = val; handleRelTypeChange(old, val) }"
                />
              </el-form-item>
              <el-form-item label="中文名称">
                <el-input v-model="selectedRelation.displayName" @input="markDirty" />
              </el-form-item>
            </div>

            <div class="form-row-2">
              <el-form-item label="起点实体约束 (Source)">
                <el-select v-model="selectedRelation.sourceLabel" style="width: 100%" @change="markDirty">
                  <el-option
                    v-for="e in draftSchema.entityTypes"
                    :key="e.label"
                    :label="`${e.displayName || e.label} (${e.label})`"
                    :value="e.label"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="终点实体约束 (Target)">
                <el-select v-model="selectedRelation.targetLabel" style="width: 100%" @change="markDirty">
                  <el-option
                    v-for="e in draftSchema.entityTypes"
                    :key="e.label"
                    :label="`${e.displayName || e.label} (${e.label})`"
                    :value="e.label"
                  />
                </el-select>
              </el-form-item>
            </div>

            <el-form-item label="关系语义说明">
              <el-input
                v-model="selectedRelation.description"
                type="textarea"
                :rows="2"
                @input="markDirty"
              />
            </el-form-item>
          </el-form>

          <div class="props-section">
            <div class="sec-head">
              <span>边属性 ({{ selectedRelation.properties?.length ?? 0 }})</span>
              <el-button size="small" text type="primary" :icon="Plus" @click="addPropertyToSelected">
                加属性
              </el-button>
            </div>
            <div class="prop-list">
              <div
                v-for="(prop, idx) in selectedRelation.properties || []"
                :key="idx"
                class="prop-edit-row"
              >
                <el-input v-model="prop.name" size="small" class="kg-mono" @input="markDirty" />
                <el-select v-model="prop.type" size="small" style="width: 92px" @change="markDirty">
                  <el-option label="STRING" value="STRING" />
                  <el-option label="NUMBER" value="NUMBER" />
                  <el-option label="BOOLEAN" value="BOOLEAN" />
                </el-select>
                <el-checkbox v-model="prop.required" @change="markDirty">必填</el-checkbox>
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
        </template>

        <div v-else class="editor-empty">
          <div style="font-size: 28px; margin-bottom: 8px">🧭</div>
          <div style="font-weight: 600">点击左侧清单或画布中的节点/边</div>
          <div style="font-size: 12px; color: var(--kg-text-muted); margin-top: 4px">
            可在此内联编辑主键、端点约束、属性定义并核对原文依据
          </div>
        </div>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.step2-page {
  height: 100%;
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  overflow: hidden;
}

.top-bar {
  flex-shrink: 0;
  padding: 9px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.top-left,
.top-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.issue-counts {
  margin-left: 6px;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.06);
}

.studio-grid {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 240px 1fr 380px;
  gap: 12px;
}

.list-col {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: 10px;
  gap: 12px;
}

.list-section {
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
  font-weight: 700;
  color: var(--kg-text-primary);
}

.item-scroll {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.type-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 7px 9px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  transition: all 0.14s ease;
}

.type-item:hover {
  border-color: #93c5fd;
}

.type-item.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.item-main {
  min-width: 0;
  flex: 1;
}

.item-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--kg-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-code {
  font-size: 10.5px;
  color: var(--kg-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  margin-top: 2px;
}

.dot-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 800;
}

.dot-badge.err {
  background: #fef2f2;
  color: #dc2626;
  border: 1px solid #fca5a5;
}

.dot-badge.warn {
  background: #fffbeb;
  color: #d97706;
  border: 1px solid #fcd34d;
}

.canvas-col {
  min-width: 0;
  height: 100%;
}

.editor-col {
  padding: 12px 14px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.editor-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--kg-border);
}

.editor-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.editor-sub {
  font-size: 11px;
  color: var(--kg-primary);
  margin-top: 2px;
}

.ungrounded-box {
  background: #fffbeb;
  border: 1px dashed #d97706;
  border-radius: 10px;
  padding: 10px;
  font-size: 12px;
  color: #92400e;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.ug-line {
  line-height: 1.45;
}

.ug-actions {
  display: flex;
  gap: 8px;
  margin-top: 4px;
}

.editor-form :deep(.el-form-item) {
  margin-bottom: 10px;
}

.form-row-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.props-section,
.evidence-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  border-top: 1px solid var(--kg-border);
  padding-top: 10px;
}

.prop-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.prop-edit-row {
  display: grid;
  grid-template-columns: 1fr 92px 54px 26px;
  gap: 5px;
  align-items: center;
}

.ev-mini-card {
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 8px;
  padding: 8px 10px;
}

.ev-mini-meta {
  font-size: 10.5px;
  color: var(--kg-primary);
  margin-bottom: 4px;
}

.ev-mini-text {
  font-size: 12px;
  color: #334155;
  line-height: 1.5;
}

.ev-empty {
  font-size: 11.5px;
  color: var(--kg-text-muted);
  background: #f8fafc;
  padding: 8px 10px;
  border-radius: 8px;
}

.editor-empty {
  margin: auto 0;
  text-align: center;
  padding: 24px 12px;
  color: var(--kg-text-secondary);
}
</style>
