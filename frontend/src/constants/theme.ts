import type { ReviewState, ExtractionProfile } from '@/types/kg'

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
    shortLabel: '错误',
    color: '#DC2626',
    bg: '#FEF2F2',
    border: '#FCA5A5',
    symbol: '!',
    opacity: 1,
    priority: 1,
    description: '必填属性缺失或违反 Schema 约束，需修正或跳过'
  },
  MISSING_ENDPOINT: {
    key: 'MISSING_ENDPOINT',
    label: '缺失端点',
    shortLabel: '缺端点',
    color: '#991B1B',
    bg: '#FEF2F2',
    border: '#DC2626',
    symbol: '?',
    opacity: 1,
    dashed: true,
    priority: 2,
    description: '关系起点或终点实体不存在，需补建端点或跳过'
  },
  CONFLICT: {
    key: 'CONFLICT',
    label: '冲突待决',
    shortLabel: '冲突',
    color: '#D97706',
    bg: '#FFFBEB',
    border: '#F59E0B',
    symbol: '⚡',
    opacity: 1,
    priority: 3,
    description: '存在跨文档多口径差异、批内重复或与现存图谱冲突'
  },
  DERIVED: {
    key: 'DERIVED',
    label: '派生推理',
    shortLabel: '派生',
    color: '#7C3AED',
    bg: '#F5F3FF',
    border: '#C4B5FD',
    symbol: '✦',
    opacity: 1,
    priority: 4,
    description: '由 Agent 结合上下文推理生成的隐含关系或属性'
  },
  READY: {
    key: 'READY',
    label: '正常就绪',
    shortLabel: '就绪',
    color: '#2563EB',
    bg: '#EFF6FF',
    border: '#93C5FD',
    symbol: '✓',
    opacity: 1,
    priority: 5,
    description: '已通过 Schema 与完整性校验，可直接幂等入图'
  },
  SKIPPED: {
    key: 'SKIPPED',
    label: '已跳过',
    shortLabel: '跳过',
    color: '#64748B',
    bg: '#F1F5F9',
    border: '#CBD5E1',
    symbol: '⊘',
    opacity: 0.45,
    priority: 6,
    description: '已标记跳过，导入 Neo4j 时将忽略此记录'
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
    displayName: 'SchemaDiscoveryAgent',
    shortName: '本体建模',
    color: '#2563EB',
    bg: '#EFF6FF'
  },
  SchemaArchitectAgent: {
    canonical: 'SchemaDiscoveryAgent',
    displayName: 'SchemaDiscoveryAgent',
    shortName: '本体建模',
    color: '#2563EB',
    bg: '#EFF6FF'
  },
  ExtractionAgent: {
    canonical: 'ExtractionAgent',
    displayName: 'ExtractionAgent',
    shortName: '图谱抽取',
    color: '#0D9488',
    bg: '#F0FDFA'
  },
  QualityCriticAgent: {
    canonical: 'QualityCriticAgent',
    displayName: 'QualityCriticAgent',
    shortName: '质量核对',
    color: '#D97706',
    bg: '#FFFBEB'
  },
  GraphQAAgent: {
    canonical: 'GraphQAAgent',
    displayName: 'GraphQAAgent',
    shortName: '图谱问答',
    color: '#7C3AED',
    bg: '#F5F3FF'
  }
}

export function resolveAgentBadge(agentName?: string): AgentBadgeMeta {
  if (!agentName) {
    return {
      canonical: 'System',
      displayName: 'WorkflowEngine',
      shortName: '状态机',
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
    displayName: agentName,
    shortName: 'Agent',
    color: '#475569',
    bg: '#F1F5F9'
  }
}

export const ENTITY_PALETTE = [
  '#2563EB',
  '#0D9488',
  '#7C3AED',
  '#D97706',
  '#0284C7',
  '#059669',
  '#E11D48',
  '#4F46E5'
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
    tag: '推荐演示',
    description: '严格保留 MW/MWh/kV 数值单位，开启跨文档多口径冲突检测与隐含拓扑推理',
    patch: {
      strictSchemaMode: true,
      enableDerivedRelations: true,
      dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
      conflictPolicy: 'MARK_CONFLICT',
      customInstructions:
        '保留所有电气与储能额定参数单位（如 MW、MWh、kV、MVA）；如多份文档对同一站点或设备的容量、功率口径不一致，请保留双方原文证据并标记 CONFLICT；尽量补全故障场景与应急预案、责任团队之间的处置关系。'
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
    name: '保守显式抽取（零派生）',
    tag: '严控幻觉',
    description: '关闭派生推理关系，仅抽取原文明确出现的实体与三元组',
    patch: {
      strictSchemaMode: true,
      enableDerivedRelations: false,
      dedupStrategy: 'BY_LABEL_AND_PRIMARY_KEY',
      conflictPolicy: 'MARK_CONFLICT',
      customInstructions:
        '仅抽取原文直接陈述的实体属性与显式关系，禁止主观推测或补齐未在文档中出现的关联。'
    }
  }
]

export const QUICK_REVIEW_REASONS = [
  '以最新运维运行台账口径为准',
  '以竣工铭牌标称设计值为准',
  '经核对两份原文，确认属于同一实体别名合并',
  '非核心辅助信息，跳过本次入图'
]

export const DEMO_QA_PROMPTS = [
  {
    title: '故障影响与处置链路（跨文档多跳）',
    question: 'PCS-A1 发生直流侧过压脱网会影响哪些站点、启动什么预案、由谁主导处置？'
  },
  {
    title: '站点拓扑与核心设备清单',
    question: '星海一号磷酸铁锂储能站接入了哪座变电站？站内配置了哪些关键设备及参数？'
  },
  {
    title: '运维责任分工查询',
    question: '星海微电网中储能系统检修专班负责哪些站点或应急预案？负责人是谁？'
  }
]
