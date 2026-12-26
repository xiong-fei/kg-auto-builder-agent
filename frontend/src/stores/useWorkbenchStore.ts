import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { projectApi } from '@/api/project'
import { documentApi } from '@/api/document'
import { systemApi } from '@/api/system'
import { subscribeRunEvents, workflowApi } from '@/api/workflow'
import { formatWorkflowStage } from '@/constants/theme'
import type {
  AgentTraceItem,
  CreateProjectReq,
  DocumentVO,
  KgSchema,
  LlmConfigUpdateReq,
  LlmConfigVO,
  ProjectSummary,
  SystemMetricsVO,
  WorkbenchStep,
  WorkflowRunDetailVO,
  WorkflowRunVO,
  WorkflowStatus
} from '@/types/kg'

const STORAGE_PROJECT_KEY = 'kg_wb_active_project_id'
const STORAGE_RUN_KEY_PREFIX = 'kg_wb_active_run_'

function isTerminalStatus(status?: WorkflowStatus): boolean {
  return status === 'COMPLETED' || status === 'FAILED'
}

function isActiveStreamingStatus(status?: WorkflowStatus): boolean {
  return (
    status === 'ANALYZING_SCHEMA' ||
    status === 'EXTRACTING_DATA' ||
    status === 'IMPORTING' ||
    status === 'WAITING_SCHEMA_APPROVAL' ||
    status === 'WAITING_DATA_REVIEW'
  )
}

export const useWorkbenchStore = defineStore('workbench', () => {
  const projects = ref<ProjectSummary[]>([])
  const activeProjectId = ref<number | null>(null)
  const activeStep = ref<WorkbenchStep>(1)

  const documents = ref<DocumentVO[]>([])
  const selectedDocIds = ref<number[]>([])

  const projectRuns = ref<WorkflowRunVO[]>([])
  const activeRun = ref<WorkflowRunDetailVO | null>(null)
  const traces = ref<AgentTraceItem[]>([])
  const sseConnected = ref(false)
  const traceDrawerOpen = ref(false)

  const llmConfig = ref<LlmConfigVO | null>(null)
  const metrics = ref<SystemMetricsVO | null>(null)
  const systemLoading = ref(false)
  const runLoading = ref(false)

  let unsubscribeSse: (() => void) | null = null
  let pollTimer: number | null = null

  const activeProject = computed(
    () => projects.value.find((p) => p.id === activeProjectId.value) ?? null
  )

  const activeRunId = computed(() => activeRun.value?.runId ?? null)

  const activeSchema = computed<KgSchema | null>(() => {
    if (activeRun.value?.schemaDraft?.entityTypes?.length) {
      return activeRun.value.schemaDraft
    }
    if (activeProject.value?.activeSchema?.entityTypes?.length) {
      return activeProject.value.activeSchema
    }
    return activeRun.value?.schemaDraft ?? activeProject.value?.activeSchema ?? null
  })

  const isRunningStage = computed(() => {
    const s = activeRun.value?.status
    return s === 'ANALYZING_SCHEMA' || s === 'EXTRACTING_DATA' || s === 'IMPORTING'
  })

  const activeBreakpoint = computed<'SCHEMA_APPROVAL' | 'DATA_REVIEW' | null>(() => {
    const s = activeRun.value?.status
    if (s === 'WAITING_SCHEMA_APPROVAL') return 'SCHEMA_APPROVAL'
    if (s === 'WAITING_DATA_REVIEW') return 'DATA_REVIEW'
    return null
  })

  const currentStageLabel = computed(() => {
    const run = activeRun.value
    if (!run) return '待启动'
    return formatWorkflowStage(run.currentStage || run.status)
  })

  const completedStageCount = computed(() => {
    const stages = new Set<string>()
    for (const t of traces.value) {
      if (t.stage) stages.add(t.stage)
    }
    if (stages.size > 0) return stages.size
    const status = activeRun.value?.status
    if (status === 'COMPLETED') return 4
    if (status === 'WAITING_DATA_REVIEW' || status === 'IMPORTING') return 3
    if (status === 'WAITING_SCHEMA_APPROVAL' || status === 'EXTRACTING_DATA') return 2
    if (status === 'ANALYZING_SCHEMA') return 1
    return 0
  })

  const hasBuiltGraph = computed(() => {
    return (
      activeRun.value?.status === 'COMPLETED' ||
      (metrics.value?.neo4j.nodeCount ?? 0) > 0
    )
  })

  function stepStatus(step: WorkbenchStep): 'completed' | 'active' | 'waiting' | 'running' | 'idle' {
    const runStatus = activeRun.value?.status
    if (step === 1) {
      if (documents.value.length > 0 && activeStep.value > 1) return 'completed'
      return activeStep.value === 1 ? 'active' : 'idle'
    }
    if (step === 2) {
      if (runStatus === 'ANALYZING_SCHEMA') return 'running'
      if (runStatus === 'WAITING_SCHEMA_APPROVAL') return 'waiting'
      if (
        runStatus === 'EXTRACTING_DATA' ||
        runStatus === 'WAITING_DATA_REVIEW' ||
        runStatus === 'IMPORTING' ||
        runStatus === 'COMPLETED' ||
        (activeProject.value?.activeSchema?.entityTypes?.length ?? 0) > 0
      ) {
        return 'completed'
      }
      return activeStep.value === 2 ? 'active' : 'idle'
    }
    if (step === 3) {
      if (runStatus === 'EXTRACTING_DATA' || runStatus === 'IMPORTING') return 'running'
      if (runStatus === 'WAITING_DATA_REVIEW') return 'waiting'
      if (runStatus === 'COMPLETED') return 'completed'
      return activeStep.value === 3 ? 'active' : 'idle'
    }
    if (step === 4) {
      if (activeStep.value === 4) return 'active'
      if (runStatus === 'COMPLETED' || (metrics.value?.neo4j.nodeCount ?? 0) > 0) return 'completed'
      return 'idle'
    }
    return 'idle'
  }

  function mergeTrace(item: AgentTraceItem) {
    const key =
      item.id !== undefined && item.id !== null
        ? String(item.id)
        : `${item.agentName}-${item.eventType}-${item.title}-${item.createdAt ?? ''}`
    const exists = traces.value.some((t) => {
      const tKey =
        t.id !== undefined && t.id !== null
          ? String(t.id)
          : `${t.agentName}-${t.eventType}-${t.title}-${t.createdAt ?? ''}`
      return tKey === key
    })
    if (!exists) {
      traces.value.push(item)
    }
  }

  function stopSseAndPolling() {
    if (unsubscribeSse) {
      unsubscribeSse()
      unsubscribeSse = null
    }
    if (pollTimer !== null) {
      window.clearInterval(pollTimer)
      pollTimer = null
    }
    sseConnected.value = false
  }

  function ensureStatusPolling(runId: string) {
    if (pollTimer !== null) {
      window.clearInterval(pollTimer)
      pollTimer = null
    }
    pollTimer = window.setInterval(async () => {
      if (!activeRun.value || activeRun.value.runId !== runId) {
        if (pollTimer !== null) {
          window.clearInterval(pollTimer)
          pollTimer = null
        }
        return
      }
      const s = activeRun.value.status
      if (s === 'ANALYZING_SCHEMA' || s === 'EXTRACTING_DATA' || s === 'IMPORTING') {
        try {
          await refreshRun(runId, true)
        } catch {
          // ignore transient poll error
        }
      } else {
        if (pollTimer !== null) {
          window.clearInterval(pollTimer)
          pollTimer = null
        }
        if (isTerminalStatus(s)) {
          stopSseAndPolling()
        }
      }
    }, 2500)
  }

  function connectRunStream(runId: string) {
    stopSseAndPolling()
    if (activeRun.value && activeRun.value.runId === runId && isTerminalStatus(activeRun.value.status)) {
      return
    }
    unsubscribeSse = subscribeRunEvents(runId, {
      onConnectionChange(connected) {
        sseConnected.value = connected
      },
      onTrace(trace) {
        mergeTrace(trace)
      },
      onStageChanged(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          activeRun.value.status = payload.status
          if (payload.currentStage) activeRun.value.currentStage = payload.currentStage
          if (typeof payload.progress === 'number') activeRun.value.progress = payload.progress
        }
        void refreshRun(payload.runId, true)
      },
      onCheckpointPaused(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          activeRun.value.status = payload.status
        }
        void refreshRun(payload.runId, true)
        void refreshMetrics()
      },
      onProgress(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          if (payload.currentStage) activeRun.value.currentStage = payload.currentStage
          if (typeof payload.progress === 'number') activeRun.value.progress = payload.progress
        }
      },
      onCompleted(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          activeRun.value.status = 'COMPLETED'
          activeRun.value.progress = 100
        }
        stopSseAndPolling()
        void refreshRun(payload.runId, true)
        void refreshMetrics()
      },
      onErrorEvent(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          activeRun.value.status = 'FAILED'
          activeRun.value.errorMessage = payload.errorMessage || '执行异常'
        }
        stopSseAndPolling()
        void refreshRun(payload.runId, true)
      }
    })
    ensureStatusPolling(runId)
  }

  async function initWorkbench() {
    await Promise.allSettled([fetchProjects(), refreshLlmConfig()])
    if (activeProjectId.value) {
      await Promise.allSettled([
        fetchDocuments(activeProjectId.value),
        refreshMetrics(),
        restoreLatestRun(activeProjectId.value)
      ])
    } else {
      await refreshMetrics().catch(() => undefined)
    }
  }

  async function fetchProjects() {
    const list = await projectApi.list()
    projects.value = list
    const savedId = Number(localStorage.getItem(STORAGE_PROJECT_KEY))
    if (savedId && list.some((p) => p.id === savedId)) {
      activeProjectId.value = savedId
    } else if (list.length > 0) {
      activeProjectId.value = list[0].id
      localStorage.setItem(STORAGE_PROJECT_KEY, String(list[0].id))
    } else {
      activeProjectId.value = null
    }
  }

  async function selectProject(projectId: number) {
    if (activeProjectId.value === projectId) return
    stopSseAndPolling()
    activeProjectId.value = projectId
    localStorage.setItem(STORAGE_PROJECT_KEY, String(projectId))
    activeRun.value = null
    projectRuns.value = []
    traces.value = []
    documents.value = []
    selectedDocIds.value = []
    activeStep.value = 1
    await Promise.allSettled([
      fetchDocuments(projectId),
      refreshMetrics(),
      restoreLatestRun(projectId)
    ])
  }

  async function createProject(payload: CreateProjectReq) {
    const created = await projectApi.create(payload)
    projects.value.unshift(created)
    await selectProject(created.id)
    return created
  }

  async function deleteProject(projectId: number) {
    await projectApi.remove(projectId)
    localStorage.removeItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`)
    projects.value = projects.value.filter((p) => p.id !== projectId)
    if (activeProjectId.value === projectId) {
      stopSseAndPolling()
      activeRun.value = null
      projectRuns.value = []
      traces.value = []
      documents.value = []
      selectedDocIds.value = []
      if (projects.value.length > 0) {
        await selectProject(projects.value[0].id)
      } else {
        activeProjectId.value = null
        localStorage.removeItem(STORAGE_PROJECT_KEY)
      }
    }
  }

  async function fetchDocuments(projectId?: number) {
    const pid = projectId ?? activeProjectId.value
    if (!pid) return
    const list = await documentApi.list(pid)
    documents.value = list
    const validIds = new Set(list.map((d) => d.id))
    const preserved = selectedDocIds.value.filter((id) => validIds.has(id))
    selectedDocIds.value = preserved.length > 0 ? preserved : list.map((d) => d.id)
  }

  /**
   * Restore saved run from localStorage; if missing or stale (e.g. brand-new browser),
   * automatically query GET /api/projects/{projectId}/runs and restore the latest run.
   */
  async function restoreLatestRun(projectId: number) {
    const savedRunId = localStorage.getItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`)
    if (savedRunId) {
      try {
        await loadRun(savedRunId, false)
        // Also fetch project runs in background for history awareness
        workflowApi.listProjectRuns(projectId).then((runs) => {
          projectRuns.value = runs
        }).catch(() => undefined)
        return
      } catch {
        localStorage.removeItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`)
      }
    }

    try {
      const runs = await workflowApi.listProjectRuns(projectId)
      projectRuns.value = runs
      if (runs.length > 0 && runs[0].runId) {
        localStorage.setItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`, runs[0].runId)
        await loadRun(runs[0].runId, false)
      }
    } catch {
      // Ignore if no runs or offline
    }
  }

  async function startNewRun(documentIds: number[], userGoal?: string) {
    if (!activeProjectId.value) throw new Error('请先选择或创建一个图谱项目')
    runLoading.value = true
    try {
      traces.value = []
      const run = await workflowApi.createRun(activeProjectId.value, {
        documentIds,
        userGoal
      })
      localStorage.setItem(`${STORAGE_RUN_KEY_PREFIX}${activeProjectId.value}`, run.runId)
      await loadRun(run.runId, true)
      activeStep.value = 2
      return run
    } finally {
      runLoading.value = false
    }
  }

  async function loadRun(runId: string, reconnectSse = true) {
    const detail = await workflowApi.getRun(runId)
    activeRun.value = detail
    if (detail.traces && detail.traces.length > 0) {
      traces.value = []
      detail.traces.forEach((t) => mergeTrace(t))
    }
    if (isTerminalStatus(detail.status)) {
      stopSseAndPolling()
    } else if (reconnectSse || isActiveStreamingStatus(detail.status)) {
      connectRunStream(runId)
    }
    return detail
  }

  async function refreshRun(runId?: string, silent = false) {
    const id = runId ?? activeRun.value?.runId
    if (!id) return null
    if (!silent) runLoading.value = true
    try {
      const detail = await workflowApi.getRun(id)
      activeRun.value = detail
      if (detail.traces && detail.traces.length > 0) {
        detail.traces.forEach((t) => mergeTrace(t))
      }
      if (isTerminalStatus(detail.status)) {
        stopSseAndPolling()
      }
      return detail
    } finally {
      if (!silent) runLoading.value = false
    }
  }

  async function refreshLlmConfig() {
    try {
      llmConfig.value = await systemApi.getLlmConfig()
    } catch {
      // Keep null if backend offline
    }
  }

  async function updateLlmConfig(payload: LlmConfigUpdateReq) {
    const updated = await systemApi.updateLlmConfig(payload)
    llmConfig.value = updated
    return updated
  }

  async function refreshMetrics() {
    systemLoading.value = true
    try {
      metrics.value = await systemApi.getMetrics(activeProjectId.value ?? undefined)
    } catch {
      // Backend offline fallback handled in UI
    } finally {
      systemLoading.value = false
    }
  }

  function setStep(step: WorkbenchStep) {
    activeStep.value = step
  }

  function openTraceDrawer() {
    traceDrawerOpen.value = true
  }

  function toggleTraceDrawer() {
    traceDrawerOpen.value = !traceDrawerOpen.value
  }

  return {
    projects,
    activeProjectId,
    activeProject,
    activeSchema,
    activeStep,
    documents,
    selectedDocIds,
    projectRuns,
    activeRun,
    activeRunId,
    traces,
    sseConnected,
    traceDrawerOpen,
    llmConfig,
    metrics,
    systemLoading,
    runLoading,
    isRunningStage,
    activeBreakpoint,
    currentStageLabel,
    completedStageCount,
    hasBuiltGraph,
    stepStatus,
    initWorkbench,
    fetchProjects,
    selectProject,
    createProject,
    deleteProject,
    fetchDocuments,
    startNewRun,
    loadRun,
    refreshRun,
    refreshLlmConfig,
    updateLlmConfig,
    refreshMetrics,
    setStep,
    openTraceDrawer,
    toggleTraceDrawer,
    connectRunStream,
    stopSseAndPolling
  }
})
