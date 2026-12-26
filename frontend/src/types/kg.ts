export type ReviewState =
  | 'READY'
  | 'DERIVED'
  | 'CONFLICT'
  | 'ERROR'
  | 'MISSING_ENDPOINT'
  | 'SKIPPED'

export type WorkflowStatus =
  | 'DRAFT'
  | 'ANALYZING_SCHEMA'
  | 'WAITING_SCHEMA_APPROVAL'
  | 'EXTRACTING_DATA'
  | 'WAITING_DATA_REVIEW'
  | 'IMPORTING'
  | 'COMPLETED'
  | 'FAILED'

export type RecordKind = 'ENTITY' | 'RELATIONSHIP'

export type ImportAction = 'INSERT' | 'CREATE' | 'UPDATE' | 'SKIP' | 'MERGE'

export type ApplySchemaMode = 'MERGE' | 'REPLACE'

export type WorkbenchStep = 1 | 2 | 3 | 4

export interface ApiResponse<T> {
  code: number
  message: string
  data: T
}

export interface ProjectSummary {
  id: number
  name: string
  description?: string
  domain?: string
  graphStoreType?: string
  schemaVersion?: number
  activeSchemaVersion?: number
  activeSchema?: KgSchema | null
  activeSchemaJson?: string
  schemaHash?: string
  documentCount?: number
  runCount?: number
  createdAt?: string
  updatedAt?: string
}

export interface CreateProjectReq {
  name: string
  description?: string
  domain?: string
  graphStoreType?: string
}

export interface ExtractionProfile {
  strictSchemaMode: boolean
  enableDerivedRelations: boolean
  dedupStrategy: string
  conflictPolicy: string
  chunkSize: number
  chunkOverlap: number
  maxEntitiesPerChunk: number
  customInstructions: string
}

export interface ExtractionProfileSaveRes {
  profile: ExtractionProfile
  profileHash: string
}

export interface DocumentVO {
  id: number
  projectId: number
  filename: string
  fileType: string
  contentSha256: string
  charCount: number
  chunkCount: number
  vectorStatus: string
  createdAt?: string
}

export interface DocumentChunkVO {
  id: number
  documentId: number
  chunkIndex: number
  pageStart: number
  pageEnd: number
  lineStart: number
  lineEnd: number
  content: string
  hasEmbedding: boolean
}

export interface SchemaPropertyDef {
  name: string
  type: 'STRING' | 'NUMBER' | 'BOOLEAN' | 'DATE' | 'LIST' | string
  required: boolean
  description?: string
}

export interface SchemaEvidenceItem {
  documentId?: number
  filename?: string
  chunkIndex?: number
  pageStart?: number
  lineStart?: number
  lineEnd?: number
  snippet: string
}

export interface EntityTypeDef {
  label: string
  displayName?: string
  primaryKey: string
  description?: string
  properties: SchemaPropertyDef[]
  evidences?: SchemaEvidenceItem[]
  grounded?: boolean
  inferredByCommonsense?: boolean
  evidenceNote?: string
  userConfirmed?: boolean
}

export interface RelationTypeDef {
  type: string
  displayName?: string
  sourceLabel: string
  targetLabel: string
  description?: string
  properties: SchemaPropertyDef[]
  evidences?: SchemaEvidenceItem[]
  grounded?: boolean
  inferredByCommonsense?: boolean
  evidenceNote?: string
  userConfirmed?: boolean
}

export interface KgSchema {
  entityTypes: EntityTypeDef[]
  relationTypes: RelationTypeDef[]
}

export interface SchemaIssue {
  severity?: 'ERROR' | 'WARNING'
  code?: string
  targetType?: 'ENTITY' | 'RELATION' | 'GLOBAL'
  targetKey?: string
  label?: string
  relationType?: string
  field?: string
  message: string
}

export interface SchemaValidateRes {
  valid: boolean
  schemaDraftVersion: number
  errors: SchemaIssue[]
  warnings: SchemaIssue[]
}

export interface SchemaApproveRes {
  projectId: number
  schemaVersion: number
  schemaHash: string
  applyMode: ApplySchemaMode
  neo4jConstraintsCreated: number
}

export interface AgentTraceItem {
  id: number | string
  runId: string
  agentName: string
  stage?: string
  eventType?: string
  title: string
  detail?: Record<string, unknown> | string | null
  durationMs?: number
  createdAt?: string
}

export interface ImportSummary {
  entitiesCreated?: number
  entitiesUpdated?: number
  relationsCreated?: number
  relationsUpdated?: number
  skippedCount?: number
  durationMs?: number
}

export interface WorkflowRunVO {
  id?: string
  runId: string
  projectId: number
  status: WorkflowStatus
  currentStage?: string
  progress?: number
  documentIds?: number[]
  userGoal?: string
  schemaDraftVersion?: number
  schemaValidatedVersion?: number
  previewVersion?: number
  validatedPreviewVersion?: number
  snapshotReused?: boolean
  snapshotReuseCount?: number
  snapshotMessage?: string
  errorMessage?: string
  createdAt?: string
  updatedAt?: string
}

export interface WorkflowRunDetailVO extends WorkflowRunVO {
  schemaDraft?: KgSchema | null
  schemaWarnings?: SchemaIssue[]
  previewStats?: Record<string, number>
  importSummary?: ImportSummary | null
  traces?: AgentTraceItem[]
}

export interface SourceLocator {
  documentId?: number
  filename?: string
  chunkId?: number
  chunkIndex?: number
  pageStart?: number
  pageEnd?: number
  lineStart?: number
  lineEnd?: number
  quote?: string
  snippet?: string
}

export interface ExtractionRecordVO {
  id: number
  runId: string
  documentId?: number
  kind: RecordKind
  generationMode?: 'EXPLICIT' | 'DERIVED' | 'MANUAL' | string
  label: string
  primaryKey: string
  sourceLabel?: string
  sourcePrimaryKey?: string
  targetLabel?: string
  targetPrimaryKey?: string
  properties: Record<string, unknown>
  existingProperties?: Record<string, unknown>
  rawValues?: Record<string, unknown>
  rawEvidence?: string[]
  sourceLocators?: SourceLocator[]
  reviewState: ReviewState
  conflictType?: string
  importAction?: ImportAction
  validationErrors?: string[]
  qualityReviewed?: boolean
  qualityReviewReason?: string
  previewVersion?: number
}

export interface PreviewPageRes {
  total: number
  page: number
  size: number
  previewVersion: number
  validatedPreviewVersion: number
  stats: Record<string, number>
  items: ExtractionRecordVO[]
}

export interface PreviewGraphNode {
  id: string
  recordId?: number
  label: string
  primaryKey: string
  displayName?: string
  reviewState: ReviewState
  conflictType?: string
  properties?: Record<string, unknown>
  missing?: boolean
}

export interface PreviewGraphEdge {
  id: string
  recordId?: number
  source: string
  target: string
  type: string
  reviewState: ReviewState
  conflictType?: string
  properties?: Record<string, unknown>
}

export interface PreviewGraphRes {
  previewVersion: number
  nodes: PreviewGraphNode[]
  edges: PreviewGraphEdge[]
  stateCounts: Record<string, number>
}

export interface EvidenceChunk {
  documentId: number
  filename: string
  chunkId?: number
  chunkIndex?: number
  pageStart?: number
  pageEnd?: number
  lineStart?: number
  lineEnd?: number
  content: string
  quote?: string
  snippet?: string
}

export interface ReviewEvidenceRes {
  record: ExtractionRecordVO
  evidences: EvidenceChunk[]
}

export interface BatchPreviewRes {
  action: string
  affectedCount: number
  previewVersion: number
  stats: Record<string, number>
}

export interface PreviewValidateRes {
  valid: boolean
  previewVersion: number
  blockingCount: number
  warningCount: number
  summaryByState: Record<string, number>
}

export interface ImportGraphRes {
  runId: string
  status: WorkflowStatus
  importSummary: ImportSummary
}

export interface GraphNode {
  id: string
  key?: string
  entityKey?: string
  displayName?: string
  label: string
  primaryKey?: string
  name?: string
  properties: Record<string, unknown>
}

export interface GraphEdge {
  id: string
  key?: string
  edgeKey?: string
  source: string
  target: string
  type: string
  properties?: Record<string, unknown>
}

export interface GraphOverviewRes {
  stats: {
    nodeCount: number
    edgeCount: number
    labelCounts: Record<string, number>
    relTypeCounts: Record<string, number>
  }
  nodes: GraphNode[]
  edges: GraphEdge[]
}

export interface GraphExpandRes {
  centerNodeId: string
  hops: number
  nodes: GraphNode[]
  edges: GraphEdge[]
}

export interface VectorHitItem {
  documentId?: number
  filename?: string
  chunkId?: number
  chunkIndex?: number
  pageStart?: number
  lineStart?: number
  lineEnd?: number
  score?: number
  snippet?: string
  content?: string
}

export interface GraphPathItem {
  pathText: string
  nodeIds: string[]
  edgeIds: string[]
  nodeKeys?: string[]
  edgeKeys?: string[]
  hops?: number
}

export interface QaAgentStep {
  step?: number
  tool?: string
  summary: string
}

export interface GraphQaResponse {
  answer: string
  vectorHits: VectorHitItem[]
  graphPaths: GraphPathItem[]
  highlightedNodeKeys: string[]
  highlightedEdgeKeys: string[]
  agentSteps: QaAgentStep[]
}

export interface LlmConfigVO {
  mode: 'auto' | 'real' | 'mock'
  effectiveMode: 'real' | 'mock'
  provider: string
  baseUrl: string
  model: string
  embeddingModel: string
  apiKeyConfigured: boolean
  apiKeyMasked: string
}

export interface LlmConfigUpdateReq {
  mode: 'auto' | 'real' | 'mock'
  provider: string
  baseUrl: string
  model: string
  embeddingModel: string
  apiKey?: string
}

export interface SystemMetricsVO {
  neo4j: {
    connected: boolean
    nodeCount: number
    edgeCount: number
    constraintCount: number
    browserUrl: string
  }
  pgvector: {
    connected: boolean
    documentCount: number
    chunkCount: number
    hnswIndexName: string
  }
}

export interface McpToolDef {
  name: string
  description: string
  inputSchema?: Record<string, unknown>
  parameters?: Record<string, unknown>
}

export interface McpCallResult {
  toolName: string
  content: unknown
  isError?: boolean
}
