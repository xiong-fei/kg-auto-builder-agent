import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { projectApi } from '@/api/project'
import { documentApi } from '@/api/document'
import { systemApi } from '@/api/system'
import { subscribeRunEvents, workflowApi } from '@/api/workflow'
import type {
  AgentTraceItem,
  CreateProjectReq,
  DocumentVO,
  LlmConfigUpdateReq,
  LlmConfigVO,
  ProjectSummary,
  SystemMetricsVO,
  WorkbenchStep,
  WorkflowRunDetailVO
} from '@/types/kg'

const STORAGE_PROJECT_KEY = 'kg_wb_active_project_id'
const STORAGE_RUN_KEY_PREFIX = 'kg_wb_active_run_'

export const useWorkbenchStore = defineStore('workbench', () => {
  const projects = ref<ProjectSummary[]>([])
  const activeProjectId = ref<number | null>(null)
  const activeStep = ref<WorkbenchStep>(1)

  const documents = ref<DocumentVO[]>([])
  const selectedDocIds = ref<number[]>([])

  const activeRun = ref<WorkflowRunDetailVO | null>(null)
  const traces = ref<AgentTraceItem[]>([])
  const sseConnected = ref(false)
  const traceDrawerOpen = ref(true)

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
        runStatus === 'COMPLETED'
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
      } else if (pollTimer !== null) {
        window.clearInterval(pollTimer)
        pollTimer = null
      }
    }, 2500)
  }

  function connectRunStream(runId: string) {
    stopSseAndPolling()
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
        void refreshRun(payload.runId, true)
        void refreshMetrics()
      },
      onErrorEvent(payload) {
        if (activeRun.value && activeRun.value.runId === payload.runId) {
          activeRun.value.status = 'FAILED'
          activeRun.value.errorMessage = payload.errorMessage || '执行异常'
        }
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
        restoreSavedRun(activeProjectId.value)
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
    traces.value = []
    documents.value = []
    selectedDocIds.value = []
    activeStep.value = 1
    await Promise.allSettled([
      fetchDocuments(projectId),
      refreshMetrics(),
      restoreSavedRun(projectId)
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
    // Auto-select all documents if nothing selected yet
    const validIds = new Set(list.map((d) => d.id))
    const preserved = selectedDocIds.value.filter((id) => validIds.has(id))
    selectedDocIds.value = preserved.length > 0 ? preserved : list.map((d) => d.id)
  }

  async function restoreSavedRun(projectId: number) {
    const savedRunId = localStorage.getItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`)
    if (!savedRunId) return
    try {
      await loadRun(savedRunId, false)
    } catch {
      localStorage.removeItem(`${STORAGE_RUN_KEY_PREFIX}${projectId}`)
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
    if (reconnectSse) {
      connectRunStream(runId)
    } else if (
      detail.status === 'ANALYZING_SCHEMA' ||
      detail.status === 'EXTRACTING_DATA' ||
      detail.status === 'IMPORTING' ||
      detail.status === 'WAITING_SCHEMA_APPROVAL' ||
      detail.status === 'WAITING_DATA_REVIEW'
    ) {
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

  function toggleTraceDrawer() {
    traceDrawerOpen.value = !traceDrawerOpen.value
  }

  return {
    projects,
    activeProjectId,
    activeProject,
    activeStep,
    documents,
    selectedDocIds,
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
    toggleTraceDrawer,
    connectRunStream,
    stopSseAndPolling
  }
})
