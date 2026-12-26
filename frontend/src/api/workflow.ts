import { request } from '@/api/http'
import type {
  AgentTraceItem,
  ApplySchemaMode,
  BatchPreviewRes,
  ExtractionRecordVO,
  ImportGraphRes,
  KgSchema,
  PreviewGraphRes,
  PreviewPageRes,
  PreviewValidateRes,
  RecordKind,
  ReviewEvidenceRes,
  ReviewState,
  SchemaApproveRes,
  SchemaValidateRes,
  WorkflowRunDetailVO,
  WorkflowRunVO,
  WorkflowStatus
} from '@/types/kg'

export interface PreviewQueryParams {
  kind?: RecordKind | ''
  reviewState?: ReviewState | ''
  conflictType?: string
  keyword?: string
  page?: number
  size?: number
}

export interface CreateRecordPayload {
  kind: RecordKind
  label: string
  primaryKey: string
  sourceLabel?: string
  sourcePrimaryKey?: string
  targetLabel?: string
  targetPrimaryKey?: string
  properties: Record<string, unknown>
}

export interface PatchRecordPayload {
  label?: string
  primaryKey?: string
  sourceLabel?: string
  sourcePrimaryKey?: string
  targetLabel?: string
  targetPrimaryKey?: string
  properties?: Record<string, unknown>
  importAction?: string
  reviewState?: ReviewState
  qualityReviewed?: boolean
  qualityReviewReason?: string
}

export interface ReviewRecordPayload {
  action?: 'FETCH_EVIDENCE' | 'ACCEPT' | 'SKIP'
  resolvedProperties?: Record<string, unknown>
  reviewReason?: string
}

export type BatchActionType =
  | 'UPDATE_EXISTING'
  | 'SKIP_EXISTING'
  | 'DEDUPLICATE'
  | 'COMPLETE_MISSING_ENDPOINTS'
  | 'SKIP_INVALID'
  | 'DELETE'

function normalizeRun<T extends WorkflowRunVO>(raw: T): T {
  const anyRaw = raw as T & { id?: string }
  if (!anyRaw.runId && anyRaw.id) {
    anyRaw.runId = anyRaw.id
  }
  return anyRaw
}

export const workflowApi = {
  async listProjectRuns(projectId: number) {
    const res = await request<WorkflowRunVO[]>({
      method: 'GET',
      url: `/projects/${projectId}/runs`
    })
    return (res ?? []).map((item) => normalizeRun(item))
  },

  async createRun(projectId: number, payload: { documentIds: number[]; userGoal?: string }) {
    const res = await request<WorkflowRunVO>({
      method: 'POST',
      url: `/projects/${projectId}/runs`,
      data: payload
    })
    return normalizeRun(res)
  },

  async getRun(runId: string) {
    const res = await request<WorkflowRunDetailVO>({
      method: 'GET',
      url: `/runs/${runId}`
    })
    return normalizeRun(res)
  },

  saveSchemaDraft(runId: string, schema: KgSchema) {
    return request<{ schemaDraftVersion: number; schema: KgSchema }>({
      method: 'PUT',
      url: `/runs/${runId}/schema/draft`,
      data: { schema }
    })
  },

  validateSchema(runId: string) {
    return request<SchemaValidateRes>({
      method: 'POST',
      url: `/runs/${runId}/schema/validate`
    })
  },

  approveSchema(runId: string, applyMode: ApplySchemaMode) {
    return request<SchemaApproveRes>({
      method: 'POST',
      url: `/runs/${runId}/schema/approve`,
      data: { applyMode }
    })
  },

  async startExtract(runId: string, forceReextract = false) {
    const res = await request<WorkflowRunVO>({
      method: 'POST',
      url: `/runs/${runId}/extract`,
      data: { forceReextract }
    })
    return normalizeRun(res)
  },

  getPreview(runId: string, params: PreviewQueryParams) {
    const cleanParams: Record<string, unknown> = {}
    if (params.kind) cleanParams.kind = params.kind
    if (params.reviewState) cleanParams.reviewState = params.reviewState
    if (params.conflictType) cleanParams.conflictType = params.conflictType
    if (params.keyword) cleanParams.keyword = params.keyword
    cleanParams.page = params.page ?? 1
    cleanParams.size = params.size ?? 50
    return request<PreviewPageRes>({
      method: 'GET',
      url: `/runs/${runId}/preview`,
      params: cleanParams
    })
  },

  getPreviewGraph(runId: string) {
    return request<PreviewGraphRes>({
      method: 'GET',
      url: `/runs/${runId}/preview/graph`
    })
  },

  createPreviewRecord(runId: string, payload: CreateRecordPayload) {
    return request<ExtractionRecordVO>({
      method: 'POST',
      url: `/runs/${runId}/preview`,
      data: payload
    })
  },

  patchPreviewRecord(runId: string, recordId: number, payload: PatchRecordPayload) {
    return request<ExtractionRecordVO>({
      method: 'PATCH',
      url: `/runs/${runId}/preview/${recordId}`,
      data: payload
    })
  },

  deletePreviewRecord(runId: string, recordId: number) {
    return request<{ deletedId: number; previewVersion: number }>({
      method: 'DELETE',
      url: `/runs/${runId}/preview/${recordId}`
    })
  },

  reviewPreviewRecord(runId: string, recordId: number, payload: ReviewRecordPayload) {
    return request<ReviewEvidenceRes>({
      method: 'POST',
      url: `/runs/${runId}/preview/${recordId}/review`,
      data: payload
    })
  },

  batchPreviewAction(runId: string, action: BatchActionType, recordIds?: number[]) {
    return request<BatchPreviewRes>({
      method: 'POST',
      url: `/runs/${runId}/preview/batch`,
      data: recordIds && recordIds.length > 0 ? { action, recordIds } : { action }
    })
  },

  validatePreview(runId: string) {
    return request<PreviewValidateRes>({
      method: 'POST',
      url: `/runs/${runId}/preview/validate`
    })
  },

  importToNeo4j(runId: string, idempotencyKey?: string) {
    return request<ImportGraphRes>({
      method: 'POST',
      url: `/runs/${runId}/import`,
      data: idempotencyKey ? { idempotencyKey } : {}
    })
  }
}

export interface RunSseHandlers {
  onOpen?: () => void
  onTrace?: (trace: AgentTraceItem) => void
  onStageChanged?: (payload: {
    runId: string
    status: WorkflowStatus
    currentStage?: string
    progress?: number
    message?: string
  }) => void
  onCheckpointPaused?: (payload: {
    runId: string
    checkpoint: 'SCHEMA_APPROVAL' | 'DATA_REVIEW' | string
    status: WorkflowStatus
    summary?: string
  }) => void
  onProgress?: (payload: {
    runId: string
    currentStage?: string
    progress?: number
    completedItems?: number
    totalItems?: number
    message?: string
  }) => void
  onCompleted?: (payload: {
    runId: string
    status: WorkflowStatus
    importSummary?: Record<string, unknown>
  }) => void
  onErrorEvent?: (payload: {
    runId: string
    status?: WorkflowStatus
    currentStage?: string
    errorMessage?: string
  }) => void
  onConnectionChange?: (connected: boolean) => void
}

/**
 * Connects to GET /api/runs/{runId}/events with automatic reconnect & history replay dedup support.
 */
export function subscribeRunEvents(runId: string, handlers: RunSseHandlers): () => void {
  let es: EventSource | null = null
  let closed = false
  let reconnectTimer: number | null = null
  let attempt = 0

  const parseSafe = <T>(raw: string): T | null => {
    try {
      return JSON.parse(raw) as T
    } catch {
      return null
    }
  }

  const connect = () => {
    if (closed) return
    es = new EventSource(`/api/runs/${encodeURIComponent(runId)}/events`)

    es.onopen = () => {
      attempt = 0
      handlers.onConnectionChange?.(true)
      handlers.onOpen?.()
    }

    es.addEventListener('AGENT_TRACE', (evt) => {
      const data = parseSafe<AgentTraceItem>((evt as MessageEvent).data)
      if (data) handlers.onTrace?.(data)
    })

    es.addEventListener('STAGE_CHANGED', (evt) => {
      const data = parseSafe<{
        runId: string
        status: WorkflowStatus
        currentStage?: string
        progress?: number
        message?: string
      }>((evt as MessageEvent).data)
      if (data) handlers.onStageChanged?.(data)
    })

    es.addEventListener('CHECKPOINT_PAUSED', (evt) => {
      const data = parseSafe<{
        runId: string
        checkpoint: string
        status: WorkflowStatus
        summary?: string
      }>((evt as MessageEvent).data)
      if (data) handlers.onCheckpointPaused?.(data)
    })

    es.addEventListener('PROGRESS', (evt) => {
      const data = parseSafe<{
        runId: string
        currentStage?: string
        progress?: number
        completedItems?: number
        totalItems?: number
        message?: string
      }>((evt as MessageEvent).data)
      if (data) handlers.onProgress?.(data)
    })

    es.addEventListener('COMPLETED', (evt) => {
      const data = parseSafe<{
        runId: string
        status: WorkflowStatus
        importSummary?: Record<string, unknown>
      }>((evt as MessageEvent).data)
      if (data) handlers.onCompleted?.(data)
    })

    es.addEventListener('ERROR', (evt) => {
      const data = parseSafe<{
        runId: string
        status?: WorkflowStatus
        currentStage?: string
        errorMessage?: string
      }>((evt as MessageEvent).data)
      if (data) handlers.onErrorEvent?.(data)
    })

    es.onmessage = (evt) => {
      const data = parseSafe<AgentTraceItem>(evt.data)
      if (data && data.title) {
        handlers.onTrace?.(data)
      }
    }

    es.onerror = () => {
      handlers.onConnectionChange?.(false)
      if (es) {
        es.close()
        es = null
      }
      if (!closed) {
        const delay = Math.min(10000, 1200 * Math.pow(1.5, attempt))
        attempt += 1
        reconnectTimer = window.setTimeout(connect, delay)
      }
    }
  }

  connect()

  return () => {
    closed = true
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (es) {
      es.close()
      es = null
    }
    handlers.onConnectionChange?.(false)
  }
}
