import type { ExtractionProfile, KgSchema, ReviewState } from '@/types/kg'

export interface ReviewStateMeta {
  key: ReviewState
  label: string
  shortLabel: string
  color: string
  bg: string
  border: string
  symbol: string
  opacity: number
  dashed?: boolean
  priority: number
  description: string
}

export const REVIEW_STATE_META: Record<ReviewState, ReviewStateMeta> = {
  ERROR: {
    key: 'ERROR',
    label: '校验错误',
    shortLabel: '校验错误',
    color: '#DC2626',
    bg: '#FEF2F2',
    border: '#FCA5A5',
    symbol: '!',
    opacity: 1,
    priority: 1,
    description: '必填属性缺失或不符合结构定义，需修正或跳过'
  },
  MISSING_ENDPOINT: {
    key: 'MISSING_ENDPOINT',
    label: '缺失关联对象',
    shortLabel: '缺失对象',
    color: '#B91C1C',
    bg: '#FEF2F2',
    border: '#FCA5A5',
    symbol: '?',
    opacity: 1,
    dashed: true,
    priority: 2,
    description: '关系引用的起点或终点对象尚未入库，需一键补全或跳过'
  },
  CONFLICT: {
    key: 'CONFLICT',
    label: '口径冲突',
    shortLabel: '冲突待决',
    color: '#D97706',
    bg: '#FFFBEB',
    border: '#FCD34D',
    symbol: '!',
    opacity: 1,
    priority: 3,
    description: '多份文档或已有图谱中同一字段取值不一致，需人工确认采用哪一口径'
  },
  DERIVED: {
    key: 'DERIVED',
    label: '推理补充',
    shortLabel: '推理补充',
    color: '#2563EB',
    bg: '#EFF6FF',
    border: '#BFDBFE',
    symbol: '·',
    opacity: 1,
    priority: 4,
    description: '结合上下文推理补全的隐含关系或属性'
  },
  READY: {
    key: 'READY',
    label: '已就绪',
    shortLabel: '已就绪',
    color: '#059669',
    bg: '#ECFDF5',
    border: '#A7F3D0',
    symbol: '✓',
    opacity: 1,
    priority: 5,
    description: '已通过核对，可直接写入知识图谱'
  },
  SKIPPED: {
    key: 'SKIPPED',
    label: '已跳过',
    shortLabel: '已跳过',
    color: '#64748B',
    bg: '#F1F5F9',
    border: '#CBD5E1',
    symbol: '—',
    opacity: 0.55,
    priority: 6,
    description: '已标记跳过，写入图谱时将忽略该条目'
  }
}

export const REVIEW_STATE_ORDER: ReviewState[] = [
  'ERROR',
  'MISSING_ENDPOINT',
  'CONFLICT',
  'DERIVED',
  'READY',
  'SKIPPED'
]

export interface AgentBadgeMeta {
  canonical: string
  displayName: string
  shortName: string
  color: string
  bg: string
}

export const AGENT_BADGES: Record<string, AgentBadgeMeta> = {
  SchemaDiscoveryAgent: {
    canonical: 'SchemaDiscoveryAgent',
    displayName: '结构建模助手',
    shortName: '结构建模',
    color: '#2563EB',
    bg: '#EFF6FF'
  },
  SchemaArchitectAgent: {
    canonical: 'SchemaDiscoveryAgent',
    displayName: '结构建模助手',
    shortName: '结构建模',
    color: '#2563EB',
    bg: '#EFF6FF'
  },
  ExtractionAgent: {
    canonical: 'ExtractionAgent',
    displayName: '信息抽取助手',
    shortName: '信息抽取',
    color: '#0D9488',
    bg: '#F0FDFA'
  },
  QualityCriticAgent: {
    canonical: 'QualityCriticAgent',
    displayName: '质量核对助手',
    shortName: '质量核对',
    color: '#D97706',
    bg: '#FFFBEB'
  },
  GraphQAAgent: {
    canonical: 'GraphQAAgent',
    displayName: '图谱问答助手',
    shortName: '图谱问答',
    color: '#0284C7',
    bg: '#F0F9FF'
  }
}

export function resolveAgentBadge(agentName?: string): AgentBadgeMeta {
  if (!agentName) {
    return {
      canonical: 'System',
      displayName: '流程引擎',
      shortName: '流程引擎',
      color: '#475569',
      bg: '#F1F5F9'
    }
  }
  const exact = AGENT_BADGES[agentName]
  if (exact) return exact
  const lower = agentName.toLowerCase()
  if (lower.includes('schema')) return AGENT_BADGES.SchemaDiscoveryAgent
  if (lower.includes('extract')) return AGENT_BADGES.ExtractionAgent
  if (lower.includes('critic') || lower.includes('quality')) return AGENT_BADGES.QualityCriticAgent
  if (lower.includes('qa') || lower.includes('rag')) return AGENT_BADGES.GraphQAAgent
  return {
    canonical: agentName,
    displayName: '流程引擎',
    shortName: '系统',
    color: '#475569',
    bg: '#F1F5F9'
  }
}

/* ==================== Chinese Label Maps (Zero Raw Code Leaks) ==================== */

const DEFAULT_ENTITY_LABELS: Record<string, string> = {
  EnergyHub: '能源枢纽',
  PowerStation: '发电站',
  StorageStation: '储能站',
  Substation: '变电站',
  DispatchCenter: '调度中心',
  Equipment: '核心设备',
  Team: '责任团队',
  FaultScenario: '故障场景',
  EmergencyProcedure: '应急预案',
  SafetyDevice: '安全装置',
  CarbonQuotaAccount: '碳配额账户'
}

const DEFAULT_RELATION_LABELS: Record<string, string> = {
  BELONGS_TO: '隶属于',
  SUPPLIES_POWER_TO: '供电至',
  CONNECTS_TO: '接入',
  DEPLOYED_IN: '部署于',
  DISPATCHES: '调度控制',
  OPERATES: '负责运维',
  MONITORS: '协同监控',
  AFFECTS: '波及影响',
  TRIGGERS_PROCEDURE: '触发预案',
  PROTECTS: '消防保护',
  LEADS_RESPONSE: '主导处置',
  HANDLES: '处置',
  CONTAINS: '包含',
  LOCATED_IN: '位于',
  RELATED_TO: '关联'
}

const DEFAULT_PROPERTY_LABELS: Record<string, string> = {
  name: '名称',
  ratedCapacity: '额定容量',
  ratedPower: '额定功率',
  installedCapacity: '装机容量',
  voltageLevel: '电压等级',
  gridVoltage: '并网电压',
  technology: '技术路线',
  cycleLife: '循环寿命',
  location: '地理位置',
  commissionYear: '投运年份',
  leader: '负责人',
  role: '职责分工',
  model: '型号规格',
  status: '运行状态',
  severity: '严重等级',
  responseTime: '响应时间',
  responseCycle: '响应周期',
  description: '说明',
  category: '类别',
  capacity: '容量',
  power: '功率',
  unit: '单位',
  area: '占地面积',
  transformerCapacity: '主变容量',
  efficiency: '性能参数',
  headcount: '团队人数',
  annualQuotaTon: '年度碳配额',
  code: '编号',
  version: '版本'
}

export function getEntityDisplayName(label?: string, schema?: KgSchema | null): string {
  if (!label) return '未分类对象'
  if (schema?.entityTypes?.length) {
    const found = schema.entityTypes.find((e) => e.label === label)
    if (found?.displayName) {
      return found.displayName.replace(/（常识补全）|\(常识补全\)/g, '').trim() || label
    }
  }
  return DEFAULT_ENTITY_LABELS[label] || label
}

export function getRelationDisplayName(relType?: string, schema?: KgSchema | null): string {
  if (!relType) return '关联'
  if (schema?.relationTypes?.length) {
    const found = schema.relationTypes.find((r) => r.type === relType)
    if (found?.displayName) return found.displayName
  }
  return DEFAULT_RELATION_LABELS[relType] || relType
}

export function getPropertyDisplayName(propKey: string): string {
  return DEFAULT_PROPERTY_LABELS[propKey] || propKey
}

export function formatConflictType(conflictType?: string): string {
  if (!conflictType || conflictType === 'NONE') return ''
  const map: Record<string, string> = {
    CROSS_DOCUMENT_CONFLICT: '跨文档口径冲突',
    MULTI_DOCUMENT_CONFLICT: '跨文档口径冲突',
    MULTI_SOURCE_CONFLICT: '多来源数值冲突',
    VALUE_CONFLICT: '属性值口径冲突',
    EXISTING_GRAPH_CONFLICT: '与已有图谱冲突',
    DB_CONFLICT: '与已有图谱冲突',
    DUPLICATE_IN_BATCH: '批内重复记录',
    DUPLICATE: '重复记录',
    MISSING_ENDPOINT: '缺失关联对象'
  }
  return map[conflictType] || '数据口径差异'
}

export function formatImportAction(action?: string): string {
  if (!action) return '合并更新'
  const map: Record<string, string> = {
    INSERT: '新建写入',
    CREATE: '新建写入',
    UPDATE: '合并更新',
    MERGE: '增量合并',
    SKIP: '跳过不入图'
  }
  return map[action.toUpperCase()] || '合并更新'
}

export function formatWorkflowStage(stage?: string): string {
  if (!stage) return '准备就绪'
  const map: Record<string, string> = {
    DRAFT: '待开始',
    INIT: '任务初始化',
    ANALYZING_SCHEMA: '分析文档结构',
    SCHEMA_DISCOVERY: '归纳概念与关系结构',
    WAITING_SCHEMA_APPROVAL: '等待确认结构',
    SCHEMA_APPROVED: '结构已确认发布',
    EXTRACTING_DATA: '抽取实体与关系',
    EXTRACTION: '信息抽取',
    QUALITY_CHECK: '质量核对与冲突体检',
    QUALITY_REVIEW: '质量核对与冲突体检',
    WAITING_DATA_REVIEW: '等待人工核对',
    IMPORTING: '写入知识图谱',
    IMPORT_GRAPH: '写入知识图谱',
    COMPLETED: '构建已完成',
    FAILED: '执行异常'
  }
  return map[stage] || stage
}

export function formatTraceEventType(eventType?: string): string {
  if (!eventType) return ''
  const map: Record<string, string> = {
    THINKING: '思考推演',
    PLAN: '任务规划',
    TOOL_CALL: '调用能力',
    TOOL_RESULT: '执行结果',
    STAGE_CHANGED: '阶段推进',
    CHECKPOINT: '人工确认点',
    CHECKPOINT_PAUSED: '等待人工确认',
    PROGRESS: '进度更新',
    SNAPSHOT_HIT: '命中缓存',
    COMPLETED: '完成',
    ERROR: '异常提示',
    INFO: '运行记录'
  }
  return map[eventType] || eventType
}

export function formatFileType(fileType?: string): string {
  const upper = (fileType || '').toUpperCase()
  if (upper === 'MD' || upper === 'MARKDOWN') return 'Markdown'
  if (upper === 'PDF') return 'PDF 文档'
  if (upper === 'DOCX' || upper === 'DOC') return 'Word 文档'
  if (upper === 'TXT') return '纯文本'
  return upper || '文档'
}

export const ENTITY_PALETTE = [
  '#2563EB',
  '#0D9488',
  '#0284C7',
  '#D97706',
  '#059669',
  '#4F46E5',
  '#E11D48',
  '#0891B2'
]

export function getEntityColor(label: string): string {
  let hash = 0
  for (let i = 0; i < label.length; i++) {
    hash = (hash * 31 + label.charCodeAt(i)) >>> 0
  }
  return ENTITY_PALETTE[hash % ENTITY_PALETTE.length]
}

export interface ExtractionPreset {
  id: string
  name: string
  tag: string
  description: string
  patch: Partial<ExtractionProfile>
}

export const EXTRACTION_PRESETS: ExtractionPreset[] = [
  {
    id: 'energy-strict',
    name: '能源与设备台账（高精度）',
    tag: '推荐',
    description: '保留 MW/MWh/kV 数值单位，开启跨文档多口径冲突检测与隐含关联推理',
    patch: {
      strictSchemaMode: true,
      enableDerivedRelations: true,
      dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
      conflictPolicy: 'MARK_CONFLICT',
      customInstructions:
        '保留所有电气与储能额定参数单位（如 MW、MWh、kV、MVA）；如多份文档对同一站点或设备的容量、功率口径不一致，请保留双方原文证据并标记冲突；补全故障场景与应急预案、责任团队之间的处置关系。'
    }
  },
  {
    id: 'balanced-general',
    name: '通用企业文档（均衡模式）',
    tag: '通用',
    description: '平衡抽取召回率与准确度，适合技术白皮书、制度规程与项目文档',
    patch: {
      strictSchemaMode: true,
      enableDerivedRelations: true,
      dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
      conflictPolicy: 'MARK_CONFLICT',
      customInstructions:
        '优先抽取明确命名的核心实体、组织角色、流程规范与因果/归属关系，每个关键结论均需附带可定位原文片段。'
    }
  },
  {
    id: 'conservative-explicit',
    name: '保守显式抽取（零推理）',
    tag: '严格原文',
    description: '关闭推理补充，仅抽取原文明确出现的对象与关系',
    patch: {
      strictSchemaMode: true,
      enableDerivedRelations: false,
      dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
      conflictPolicy: 'MARK_CONFLICT',
      customInstructions:
        '仅抽取原文直接陈述的实体属性与显式关系，不推测或补齐未在文档中出现的关联。'
    }
  }
]

export const QUICK_REVIEW_REASONS = [
  '以最新运维运行台账口径为准',
  '以竣工铭牌标称设计值为准',
  '核对原文确认为同一对象合并',
  '非核心辅助信息，跳过本次入图'
]

export interface DemoQaPrompt {
  tag: string
  title: string
  question: string
}

export const DEMO_QA_PROMPTS: DemoQaPrompt[] = [
  {
    tag: '多跳应急联动',
    title: 'PCS-A1 过压脱网影响与应急处置链路',
    question: 'PCS-A1 发生直流侧过压脱网会影响哪些站点、启动什么预案、由谁主导处置？'
  },
  {
    tag: '口径冲突核实',
    title: '星海一号储能站当前可用容量口径',
    question: '星海一号磷酸铁锂储能站目前的额定可用容量是多少？白皮书和运维规程的口径有何差异？'
  },
  {
    tag: '供电拓扑溯源',
    title: '星海一号储能站并网路径与站内设备',
    question: '星海一号磷酸铁锂储能站接入了哪座变电站？站内配置了哪些关键设备及参数？'
  }
]
