<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Plus,
  Delete,
  Cpu,
  Connection,
  Operation,
  Check
} from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import MetricsPopover from '@/components/layout/MetricsPopover.vue'
import LlmConfigDialog from '@/components/layout/LlmConfigDialog.vue'
import McpDebugDrawer from '@/components/layout/McpDebugDrawer.vue'
import AgentTraceDrawer from '@/components/layout/AgentTraceDrawer.vue'
import StatusBanner from '@/components/common/StatusBanner.vue'
import type { WorkbenchStep } from '@/types/kg'

const store = useWorkbenchStore()

const llmDialogOpen = ref(false)
const mcpDrawerOpen = ref(false)
const createProjectOpen = ref(false)
const creatingProject = ref(false)
const metricsPopoverRef = ref<{ close: () => void } | null>(null)

function openLlmDialog() {
  metricsPopoverRef.value?.close()
  llmDialogOpen.value = true
}

function openMcpDrawer() {
  metricsPopoverRef.value?.close()
  mcpDrawerOpen.value = true
}

const projectForm = reactive({
  name: '',
  domain: '能源微电网',
  description: ''
})

const steps: Array<{
  step: WorkbenchStep
  num: string
  title: string
  badge?: string
}> = [
  { step: 1, num: '①', title: '文档接入' },
  { step: 2, num: '②', title: 'Schema 建模', badge: '断点1' },
  { step: 3, num: '③', title: '抽取核对', badge: '断点2' },
  { step: 4, num: '④', title: '探索与问答' }
]

const llmBadgeLabel = computed(() => {
  if (!store.llmConfig) return '模型未检测'
  if (store.llmConfig.effectiveMode === 'real') {
    return `真模型 · ${store.llmConfig.model || store.llmConfig.provider}`
  }
  return 'Mock 演示模式'
})

const bannerConfig = computed(() => {
  const run = store.activeRun
  if (!run) return null
  if (run.status === 'FAILED') {
    return {
      tone: 'danger' as const,
      statusText: '构建流水线执行失败',
      reasonText: run.errorMessage || '后端任务执行过程中遇到异常，详情见右侧 Agent 轨迹',
      nextStepText: '请检查模型配置或后端日志，修复后可重新发起当前步骤',
      actionLabel: '查看 Agent 轨迹',
      onAction: () => {
        if (!store.traceDrawerOpen) store.toggleTraceDrawer()
      }
    }
  }
  if (run.status === 'WAITING_SCHEMA_APPROVAL' && store.activeStep !== 2) {
    return {
      tone: 'warning' as const,
      statusText: '断点 1 挂起：等待确认 Schema 本体草稿',
      reasonText: 'SchemaDiscoveryAgent 已从选中文档提炼出实体、主键与关系结构，发布前需人工把关',
      nextStepText: '点击前往 Step 2 核对并发布 Schema 约束到 Neo4j',
      actionLabel: '前往断点 1 审批',
      onAction: () => store.setStep(2)
    }
  }
  if (run.status === 'WAITING_DATA_REVIEW' && store.activeStep !== 3) {
    return {
      tone: 'warning' as const,
      statusText: '断点 2 挂起：等待核对候选实体与冲突',
      reasonText: 'QualityCriticAgent 已完成多口径冲突检测与缺失端点排查，需清零阻断项后再入图',
      nextStepText: '点击前往 Step 3 质量核对台完成裁决并幂等写入 Neo4j',
      actionLabel: '前往断点 2 核对',
      onAction: () => store.setStep(3)
    }
  }
  return null
})

function handleSelectProject(val: number) {
  void store.selectProject(val)
}

async function handleCreateProject() {
  if (!projectForm.name.trim()) {
    ElMessage.warning('请输入项目名称')
    return
  }
  creatingProject.value = true
  try {
    await store.createProject({
      name: projectForm.name.trim(),
      domain: projectForm.domain.trim() || undefined,
      description: projectForm.description.trim() || undefined,
      graphStoreType: 'NEO4J'
    })
    ElMessage.success(`项目「${projectForm.name.trim()}」已创建并切换`)
    projectForm.name = ''
    projectForm.description = ''
    createProjectOpen.value = false
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '创建项目失败')
  } finally {
    creatingProject.value = false
  }
}

async function handleDeleteCurrentProject() {
  const proj = store.activeProject
  if (!proj) return
  try {
    await ElMessageBox.confirm(
      `确定删除项目「${proj.name}」吗？该操作将级联清理 PostgreSQL 文档切片与 Neo4j 中该项目的所有图谱数据，无法恢复。`,
      '危险操作确认',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        confirmButtonClass: 'el-button--danger'
      }
    )
    await store.deleteProject(proj.id)
    ElMessage.success(`已删除项目「${proj.name}」`)
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(err instanceof Error ? err.message : '删除项目失败')
    }
  }
}
</script>

<template>
  <div class="app-shell">
    <!-- 56px Sticky Topbar -->
    <header class="topbar">
      <div class="topbar-left">
        <div class="brand" @click="store.setStep(1)">
          <div class="brand-logo">KG</div>
          <div class="brand-text">
            <div class="brand-title">KG Auto-Builder</div>
            <div class="brand-sub">通用知识图谱自动构建 Agent</div>
          </div>
        </div>

        <div class="divider" />

        <div class="project-switcher">
          <el-select
            :model-value="store.activeProjectId ?? undefined"
            placeholder="选择图谱项目"
            size="default"
            style="width: 196px"
            @change="handleSelectProject"
          >
            <el-option
              v-for="p in store.projects"
              :key="p.id"
              :label="p.name"
              :value="p.id"
            >
              <div class="proj-opt">
                <span>{{ p.name }}</span>
                <span v-if="p.domain" class="proj-domain">{{ p.domain }}</span>
              </div>
            </el-option>
          </el-select>
          <el-button
            :icon="Plus"
            size="default"
            title="新建图谱项目"
            @click="createProjectOpen = true"
          />
          <el-button
            v-if="store.activeProject"
            :icon="Delete"
            size="default"
            title="删除当前项目"
            @click="handleDeleteCurrentProject"
          />
        </div>
      </div>

      <!-- 4-Step Horizontal Progress Stepper -->
      <nav class="stepper" aria-label="构建流程步骤">
        <template v-for="(s, idx) in steps" :key="s.step">
          <button
            type="button"
            class="step-pill"
            :class="[
              `is-${store.stepStatus(s.step)}`,
              { current: store.activeStep === s.step }
            ]"
            @click="store.setStep(s.step)"
          >
            <span class="step-num">
              <el-icon v-if="store.stepStatus(s.step) === 'completed'"><Check /></el-icon>
              <template v-else>{{ s.num }}</template>
            </span>
            <span class="step-title">{{ s.title }}</span>
            <span v-if="s.badge" class="step-bp-tag">
              <span
                v-if="store.stepStatus(s.step) === 'waiting'"
                class="kg-pulse-dot"
                style="width: 6px; height: 6px"
              />
              {{ s.badge }}
            </span>
          </button>
          <span v-if="idx < steps.length - 1" class="step-arrow">›</span>
        </template>
      </nav>

      <!-- Right Action Controls -->
      <div class="topbar-right">
        <MetricsPopover ref="metricsPopoverRef" />

        <button
          type="button"
          class="action-chip"
          :class="{ real: store.llmConfig?.effectiveMode === 'real' }"
          title="查看或热切换运行态大模型"
          @click="openLlmDialog"
        >
          <el-icon><Cpu /></el-icon>
          <span>{{ llmBadgeLabel }}</span>
        </button>

        <button
          type="button"
          class="action-chip"
          title="打开 MCP 协议工具调试抽屉"
          @click="openMcpDrawer"
        >
          <el-icon><Connection /></el-icon>
          <span>MCP 调试</span>
        </button>

        <button
          type="button"
          class="action-chip"
          :class="{ active: store.traceDrawerOpen }"
          title="展开/收起右侧 Agent 实时思维流"
          @click="store.toggleTraceDrawer()"
        >
          <el-icon><Operation /></el-icon>
          <span>Agent 轨迹</span>
          <span v-if="store.traces.length > 0" class="trace-count kg-mono">
            {{ store.traces.length }}
          </span>
        </button>
      </div>
    </header>

    <!-- Global Breakpoint / Error Banner -->
    <div v-if="bannerConfig" class="global-banner-wrap">
      <StatusBanner
        :tone="bannerConfig.tone"
        :status-text="bannerConfig.statusText"
        :reason-text="bannerConfig.reasonText"
        :next-step-text="bannerConfig.nextStepText"
        :action-label="bannerConfig.actionLabel"
        compact
        @action="bannerConfig.onAction"
      />
    </div>

    <!-- Main Content + Collapsible Trace Drawer -->
    <div class="workspace-body">
      <main class="main-stage">
        <slot />
      </main>
      <AgentTraceDrawer v-show="store.traceDrawerOpen" />
    </div>

    <!-- Dialogs & Drawers -->
    <LlmConfigDialog v-model="llmDialogOpen" />
    <McpDebugDrawer v-model="mcpDrawerOpen" />

    <el-dialog v-model="createProjectOpen" title="✨ 新建知识图谱项目" width="460px">
      <el-form label-width="84px">
        <el-form-item label="项目名称" required>
          <el-input
            v-model="projectForm.name"
            placeholder="例如：星海微电网能源知识图谱"
            @keyup.enter="handleCreateProject"
          />
        </el-form-item>
        <el-form-item label="所属领域">
          <el-input v-model="projectForm.domain" placeholder="能源微电网 / 金融合规 / 医疗运维" />
        </el-form-item>
        <el-form-item label="项目简介">
          <el-input
            v-model="projectForm.description"
            type="textarea"
            :rows="3"
            placeholder="简要说明图谱业务目标与文档来源"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createProjectOpen = false">取消</el-button>
        <el-button type="primary" :loading="creatingProject" @click="handleCreateProject">
          创建并进入
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100vh;
  overflow: hidden;
  background: var(--kg-bg-page);
}

.topbar {
  height: 56px;
  flex-shrink: 0;
  background: #ffffff;
  border-bottom: 1px solid var(--kg-border);
  padding: 0 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  position: sticky;
  top: 0;
  z-index: 40;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.brand {
  display: flex;
  align-items: center;
  gap: 9px;
  cursor: pointer;
  flex-shrink: 0;
}

.brand-logo {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: linear-gradient(135deg, #2563eb, #7c3aed);
  color: #ffffff;
  font-weight: 800;
  font-size: 13px;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: -0.02em;
  box-shadow: 0 2px 8px rgba(37, 99, 235, 0.25);
}

.brand-text {
  line-height: 1.15;
}

.brand-title {
  font-size: 14px;
  font-weight: 800;
  color: var(--kg-text-primary);
  letter-spacing: -0.02em;
}

.brand-sub {
  font-size: 10px;
  color: var(--kg-text-muted);
}

.divider {
  width: 1px;
  height: 24px;
  background: var(--kg-border);
}

.project-switcher {
  display: flex;
  align-items: center;
  gap: 6px;
}

.proj-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.proj-domain {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.stepper {
  display: flex;
  align-items: center;
  gap: 6px;
  background: #f8fafc;
  padding: 4px 8px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
}

.step-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 10px;
  border-radius: 7px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--kg-text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
  white-space: nowrap;
}

.step-pill:hover {
  background: #ffffff;
  color: var(--kg-text-primary);
}

.step-pill.current {
  background: #ffffff;
  border-color: #bfdbfe;
  color: var(--kg-primary);
  font-weight: 700;
  box-shadow: var(--kg-shadow-sm);
}

.step-pill.is-waiting {
  border-color: #fcd34d;
  background: #fffbeb;
  color: #b45309;
  font-weight: 600;
}

.step-pill.is-completed:not(.current) {
  color: #059669;
}

.step-pill.is-running {
  border-color: #c4b5fd;
  background: #f5f3ff;
  color: #6d28d9;
}

.step-num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
}

.step-bp-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.06);
  color: inherit;
}

.step-arrow {
  color: #cbd5e1;
  font-size: 14px;
  user-select: none;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.action-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-primary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
  white-space: nowrap;
}

.action-chip:hover {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
}

.action-chip.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
}

.action-chip.real {
  border-color: #a7f3d0;
  background: #ecfdf5;
  color: #047857;
}

.trace-count {
  font-size: 10px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--kg-primary);
  color: #ffffff;
  line-height: 16px;
}

.global-banner-wrap {
  padding: 8px 16px 0;
  flex-shrink: 0;
}

.workspace-body {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
}

.main-stage {
  flex: 1;
  min-width: 0;
  height: 100%;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
</style>
