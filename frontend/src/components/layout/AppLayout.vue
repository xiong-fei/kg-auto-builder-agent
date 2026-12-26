<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Plus,
  Delete,
  Clock,
  Check,
  ArrowDown,
  Loading
} from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import SystemStatusDrawer from '@/components/layout/SystemStatusDrawer.vue'
import AgentTraceDrawer from '@/components/layout/AgentTraceDrawer.vue'
import StatusBanner from '@/components/common/StatusBanner.vue'
import type { WorkbenchStep } from '@/types/kg'

const store = useWorkbenchStore()

const systemDrawerOpen = ref(false)
const createProjectOpen = ref(false)
const creatingProject = ref(false)

const projectForm = reactive({
  name: '',
  domain: '能源微电网',
  description: ''
})

const steps: Array<{
  step: WorkbenchStep
  num: number
  title: string
}> = [
  { step: 1, num: 1, title: '导入文档' },
  { step: 2, num: 2, title: '确认结构' },
  { step: 3, num: 3, title: '核对数据' },
  { step: 4, num: 4, title: '探索与问答' }
]

const serviceReady = computed(() => {
  if (!store.metrics) return false
  return Boolean(store.metrics.neo4j?.connected && store.metrics.pgvector?.connected)
})

const hasTraces = computed(() => store.traces.length > 0 || Boolean(store.activeRun))

const summaryCapsuleText = computed(() => {
  const run = store.activeRun
  if (!run) return ''
  if (run.status === 'COMPLETED') {
    return `已完成 · 共 ${store.completedStageCount} 阶段`
  }
  if (run.status === 'WAITING_SCHEMA_APPROVAL') {
    return '待确认结构 · 可查看分析过程'
  }
  if (run.status === 'WAITING_DATA_REVIEW') {
    return '待核对数据 · 可查看抽取过程'
  }
  if (run.status === 'FAILED') {
    return '执行异常 · 查看错误记录'
  }
  return ''
})

const showCompactSummary = computed(() => {
  return Boolean(
    !store.isRunningStage &&
      store.activeRun &&
      summaryCapsuleText.value &&
      store.activeStep !== 1
  )
})

const globalBanner = computed(() => {
  const run = store.activeRun
  if (!run) return null
  if (run.status === 'FAILED') {
    return {
      tone: 'danger' as const,
      message: `构建任务执行异常：${run.errorMessage || '请打开运行记录排查原因后重试。'}`,
      actionLabel: '查看运行记录',
      onAction: () => store.openTraceDrawer()
    }
  }
  if (run.status === 'WAITING_SCHEMA_APPROVAL' && store.activeStep !== 2) {
    return {
      tone: 'warning' as const,
      message: '文档结构已梳理完毕，请前往「确认结构」审核实体与关系后再开始抽取。',
      actionLabel: '前往确认结构',
      onAction: () => store.setStep(2)
    }
  }
  if (run.status === 'WAITING_DATA_REVIEW' && store.activeStep !== 3) {
    return {
      tone: 'warning' as const,
      message: '数据抽取与冲突检查已完成，请前往「核对数据」处理待确认项后写入图谱。',
      actionLabel: '前往核对数据',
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
    ElMessage.success(`已创建并切换到「${projectForm.name.trim()}」`)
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
      `确定删除项目「${proj.name}」吗？该操作会同步清理该项目的文档分段与图谱数据，且无法恢复。`,
      '确认删除项目',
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
    <!-- 56px Minimalist Topbar (Zero Overlap at 1280px & 1440px) -->
    <header class="topbar">
      <div class="topbar-left">
        <div class="brand" @click="store.setStep(1)">
          <div class="brand-logo">KG</div>
          <span class="brand-title">KG Builder</span>
        </div>

        <div class="v-divider" />

        <el-select
          :model-value="store.activeProjectId ?? undefined"
          placeholder="选择项目"
          size="default"
          class="project-select"
          @change="handleSelectProject"
        >
          <el-option
            v-for="p in store.projects"
            :key="p.id"
            :label="p.name"
            :value="p.id"
          >
            <div class="proj-opt">
              <span class="proj-opt-name">{{ p.name }}</span>
              <span v-if="p.documentCount !== undefined" class="proj-opt-meta">
                {{ p.documentCount }} 篇
              </span>
            </div>
          </el-option>

          <template #footer>
            <div class="proj-dropdown-footer">
              <button
                type="button"
                class="footer-act primary"
                @click="createProjectOpen = true"
              >
                <el-icon><Plus /></el-icon>
                <span>新建项目</span>
              </button>
              <button
                v-if="store.activeProject"
                type="button"
                class="footer-act danger"
                @click="handleDeleteCurrentProject"
              >
                <el-icon><Delete /></el-icon>
                <span>删除当前项目</span>
              </button>
            </div>
          </template>
        </el-select>
      </div>

      <!-- Center: Clean 4-Step Progress Stepper -->
      <nav class="stepper" aria-label="构建流程">
        <template v-for="(s, idx) in steps" :key="s.step">
          <button
            type="button"
            class="step-item"
            :class="[
              `is-${store.stepStatus(s.step)}`,
              { current: store.activeStep === s.step }
            ]"
            @click="store.setStep(s.step)"
          >
            <span class="step-index">
              <el-icon v-if="store.stepStatus(s.step) === 'completed' && store.activeStep !== s.step">
                <Check />
              </el-icon>
              <template v-else>{{ s.num }}</template>
            </span>
            <span class="step-label">{{ s.title }}</span>
            <span
              v-if="store.stepStatus(s.step) === 'waiting'"
              class="kg-pulse-dot step-wait-dot"
              title="等待人工确认"
            />
          </button>
          <span v-if="idx < steps.length - 1" class="step-sep" aria-hidden="true" />
        </template>
      </nav>

      <!-- Right: 2 Compact Light Controls -->
      <div class="topbar-right">
        <button
          type="button"
          class="status-chip"
          :class="{ ready: serviceReady }"
          title="查看双库实证、模型配置与 MCP 调试"
          @click="systemDrawerOpen = true"
        >
          <span class="status-dot" />
          <span>{{ serviceReady ? '服务就绪' : '服务检查' }}</span>
        </button>

        <button
          type="button"
          class="trace-icon-btn"
          :class="{ active: store.traceDrawerOpen, hasData: hasTraces }"
          title="查看运行记录与执行过程"
          @click="store.toggleTraceDrawer()"
        >
          <el-icon><Clock /></el-icon>
          <span class="trace-btn-text">运行记录</span>
          <span v-if="store.isRunningStage" class="running-dot" />
        </button>
      </div>
    </header>

    <!-- Single-Sentence Global Alert Banner (only on failure or pending approval on another step) -->
    <div v-if="globalBanner" class="global-banner-wrap">
      <StatusBanner
        :tone="globalBanner.tone"
        :message="globalBanner.message"
        :action-label="globalBanner.actionLabel"
        compact
        @action="globalBanner.onAction"
      />
    </div>

    <!-- Running Progress Strip OR Compact Summary Capsule -->
    <div v-if="store.isRunningStage" class="floating-run-bar">
      <div class="run-bar-inner">
        <el-icon class="is-loading spin-icon"><Loading /></el-icon>
        <span class="run-stage-text">正在{{ store.currentStageLabel }}</span>
        <div class="run-progress-track">
          <div
            class="run-progress-fill"
            :style="{ width: `${Math.max(12, store.activeRun?.progress ?? 35)}%` }"
          />
        </div>
        <span class="run-pct kg-mono">{{ store.activeRun?.progress ?? 35 }}%</span>
        <button type="button" class="run-link-btn" @click="store.openTraceDrawer()">
          查看过程
        </button>
      </div>
    </div>

    <!-- Full-Width Main Workspace (Trace Drawer is Overlay, Never Squeezes Canvas!) -->
    <main class="main-stage">
      <!-- Top-Right Single-Line Summary Capsule when Completed / Paused -->
      <div v-if="showCompactSummary" class="summary-strip">
        <button
          type="button"
          class="summary-capsule"
          :class="{ warn: Boolean(store.activeBreakpoint), err: store.activeRun?.status === 'FAILED' }"
          @click="store.openTraceDrawer()"
        >
          <span class="cap-dot" />
          <span>{{ summaryCapsuleText }}</span>
          <span class="cap-sep">·</span>
          <span class="cap-link">查看过程</span>
          <el-icon><ArrowDown /></el-icon>
        </button>
      </div>

      <div class="stage-slot">
        <slot />
      </div>
    </main>

    <!-- Overlay Drawers -->
    <SystemStatusDrawer v-model="systemDrawerOpen" />
    <AgentTraceDrawer />

    <!-- Create Project Dialog -->
    <el-dialog v-model="createProjectOpen" title="新建知识图谱项目" width="440px">
      <el-form label-position="top">
        <el-form-item label="项目名称" required>
          <el-input
            v-model="projectForm.name"
            placeholder="例如：星海微电网能源知识图谱"
            @keyup.enter="handleCreateProject"
          />
        </el-form-item>
        <el-form-item label="业务领域">
          <el-input v-model="projectForm.domain" placeholder="如：能源微电网 / 设备运维 / 制度合规" />
        </el-form-item>
        <el-form-item label="项目说明（可选）">
          <el-input
            v-model="projectForm.description"
            type="textarea"
            :rows="3"
            placeholder="简述文档来源和想要查询的问题"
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
  padding: 0 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  position: relative;
  z-index: 40;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  flex-shrink: 0;
}

.brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  flex-shrink: 0;
}

.brand-logo {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  background: var(--kg-primary);
  color: #ffffff;
  font-weight: 700;
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: -0.02em;
}

.brand-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--kg-text-primary);
  letter-spacing: -0.02em;
  white-space: nowrap;
}

.v-divider {
  width: 1px;
  height: 20px;
  background: var(--kg-border);
  flex-shrink: 0;
}

.project-select {
  width: 200px;
}

.proj-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.proj-opt-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.proj-opt-meta {
  font-size: 11px;
  color: var(--kg-text-muted);
  flex-shrink: 0;
}

.proj-dropdown-footer {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 2px 0;
}

.footer-act {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 7px 10px;
  border: none;
  border-radius: 6px;
  background: transparent;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  text-align: left;
  transition: background 0.14s ease;
}

.footer-act.primary {
  color: var(--kg-primary);
}

.footer-act.primary:hover {
  background: var(--kg-primary-soft);
}

.footer-act.danger {
  color: #dc2626;
}

.footer-act.danger:hover {
  background: #fef2f2;
}

/* Center Stepper */
.stepper {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.step-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 11px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--kg-text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.16s ease;
}

.step-item:hover {
  background: #f1f5f9;
  color: var(--kg-text-primary);
}

.step-item.current {
  background: var(--kg-primary-soft);
  border-color: #dbeafe;
  color: var(--kg-primary);
  font-weight: 600;
}

.step-item.is-completed:not(.current) {
  color: var(--kg-text-primary);
}

.step-index {
  width: 18px;
  height: 18px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #475569;
  font-size: 11px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.step-item.current .step-index {
  background: var(--kg-primary);
  color: #ffffff;
}

.step-item.is-completed:not(.current) .step-index {
  background: #dcfce7;
  color: #15803d;
}

.step-item.is-waiting .step-index {
  background: #fef3c7;
  color: #b45309;
}

.step-wait-dot {
  margin-left: 2px;
}

.step-sep {
  width: 18px;
  height: 1px;
  background: #cbd5e1;
  flex-shrink: 0;
}

/* Right Compact Controls */
.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.status-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.16s ease;
}

.status-chip:hover {
  border-color: var(--kg-border-strong);
  background: #f8fafc;
  color: var(--kg-text-primary);
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: #f59e0b;
}

.status-chip.ready .status-dot {
  background: #10b981;
}

.trace-icon-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 11px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.16s ease;
}

.trace-icon-btn:hover,
.trace-icon-btn.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
}

.trace-icon-btn.hasData {
  color: var(--kg-text-primary);
}

.running-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--kg-primary);
}

.global-banner-wrap {
  padding: 8px 20px 0;
  flex-shrink: 0;
}

/* Running Floating Strip */
.floating-run-bar {
  padding: 8px 20px 0;
  flex-shrink: 0;
}

.run-bar-inner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  border-radius: 10px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  color: #1e40af;
  font-size: 12.5px;
  font-weight: 500;
}

.spin-icon {
  font-size: 15px;
  color: var(--kg-primary);
}

.run-progress-track {
  flex: 1;
  max-width: 240px;
  height: 5px;
  border-radius: 999px;
  background: #dbeafe;
  overflow: hidden;
}

.run-progress-fill {
  height: 100%;
  background: var(--kg-primary);
  border-radius: 999px;
  transition: width 0.3s ease;
}

.run-pct {
  font-size: 11.5px;
  color: #1d4ed8;
}

.run-link-btn {
  margin-left: auto;
  border: none;
  background: transparent;
  color: var(--kg-primary);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
}

.run-link-btn:hover {
  text-decoration: underline;
}

.main-stage {
  position: relative;
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.summary-strip {
  display: flex;
  justify-content: flex-end;
  padding: 8px 20px 0;
  flex-shrink: 0;
}

.stage-slot {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.summary-capsule {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.16s ease;
}

.summary-capsule:hover {
  border-color: var(--kg-primary);
  color: var(--kg-text-primary);
}

.cap-sep {
  color: #cbd5e1;
}

.cap-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: #10b981;
}

.summary-capsule.warn .cap-dot {
  background: #f59e0b;
}

.summary-capsule.err .cap-dot {
  background: #dc2626;
}

.cap-link {
  color: var(--kg-primary);
  font-weight: 600;
}

@media (max-width: 1320px) {
  .topbar {
    padding: 0 14px;
    gap: 10px;
  }
  .project-select {
    width: 168px;
  }
  .step-item {
    padding: 0 8px;
    font-size: 12.5px;
  }
  .step-sep {
    width: 10px;
  }
}
</style>
