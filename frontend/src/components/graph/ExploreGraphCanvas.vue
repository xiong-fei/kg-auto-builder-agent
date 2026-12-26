<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent, type LayoutOptions } from '@antv/g6'
import {
  ArrowDown,
  Filter,
  FullScreen,
  Refresh,
  Search,
  ZoomIn,
  ZoomOut
} from '@element-plus/icons-vue'
import type { GraphEdge, GraphNode, KgSchema } from '@/types/kg'
import {
  getEntityColor,
  getEntityDisplayName,
  getRelationDisplayName
} from '@/constants/theme'
import { truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

function createExploreLayout(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 78,
      ranksep: 150
    }
  }
  if (mode === 'circular') {
    return {
      type: 'circular',
      radius: 280
    }
  }
  return {
    type: 'd3-force',
    preventOverlap: true,
    nodeSize: 102,
    collide: {
      radius: 70,
      strength: 0.95
    },
    link: {
      distance: 195
    },
    manyBody: {
      strength: -540
    },
    x: { strength: 0.08 },
    y: { strength: 0.08 }
  }
}

const props = defineProps<{
  nodes: GraphNode[]
  edges: GraphEdge[]
  schema?: KgSchema | null
  activeLabels: string[]
  highlightNodeKeys: string[]
  highlightEdgeKeys: string[]
  highlightLabel?: string
  stats: {
    nodeCount: number
    edgeCount: number
    labelCounts: Record<string, number>
    relTypeCounts: Record<string, number>
  }
  expandingNodeId?: string | null
}>()

const emit = defineEmits<{
  'update:activeLabels': [labels: string[]]
  selectNode: [node: GraphNode]
  expandNode: [node: GraphNode]
  resetHighlight: []
  refresh: []
}>()

const containerRef = ref<HTMLElement | null>(null)
const layoutMode = ref<G6LayoutMode>('force')
const searchKeyword = ref('')
const filterPopoverVisible = ref(false)
let graph: Graph | null = null
let resizeObserver: ResizeObserver | null = null
let renderSeq = 0

const allLabels = computed(() => {
  const fromStats = Object.keys(props.stats.labelCounts || {})
  const fromNodes = Array.from(new Set(props.nodes.map((n) => n.label).filter(Boolean)))
  return Array.from(new Set([...fromStats, ...fromNodes]))
})

const filteredNodes = computed(() => {
  const allowSet = new Set(props.activeLabels)
  if (allowSet.size === 0) return props.nodes
  return props.nodes.filter((n) => allowSet.has(n.label))
})

const filteredEdges = computed(() => {
  const allowedNodeIds = new Set(filteredNodes.value.map((n) => n.id))
  return props.edges.filter((e) => allowedNodeIds.has(e.source) && allowedNodeIds.has(e.target))
})

const hasHighlights = computed(
  () => props.highlightNodeKeys.length > 0 || props.highlightEdgeKeys.length > 0
)

const filterButtonText = computed(() => {
  const total = allLabels.value.length
  const selected = props.activeLabels.length
  if (total === 0 || selected === 0 || selected === total) {
    return `类型筛选 (全部 ${total} 类)`
  }
  return `类型筛选 (${selected}/${total} 类)`
})

function nodeDisplayTitle(node: GraphNode): string {
  return (
    node.displayName ||
    node.name ||
    node.primaryKey ||
    String(node.properties?.name ?? '') ||
    node.key ||
    node.id
  )
}

function matchesHighlightNode(node: GraphNode, keys: Set<string>): boolean {
  if (keys.has(node.id)) return true
  if (node.key && keys.has(node.key)) return true
  if (node.entityKey && keys.has(node.entityKey)) return true
  if (node.primaryKey && keys.has(node.primaryKey)) return true
  if (node.displayName && keys.has(node.displayName)) return true
  const propName = String(node.properties?.name ?? '')
  if (propName && keys.has(propName)) return true
  if (node.label && node.primaryKey && keys.has(`${node.label}:${node.primaryKey}`)) return true
  return false
}

function matchesHighlightEdge(edge: GraphEdge, keys: Set<string>): boolean {
  if (keys.has(edge.id)) return true
  if (edge.key && keys.has(edge.key)) return true
  if (edge.edgeKey && keys.has(edge.edgeKey)) return true
  return false
}

function buildGraphData(): GraphData {
  const nodes = filteredNodes.value.map((n) => {
    const color = getEntityColor(n.label)
    const title = nodeDisplayTitle(n)
    const cnType = getEntityDisplayName(n.label, props.schema)
    return {
      id: n.id,
      data: {
        raw: n,
        label: n.label,
        title
      },
      style: {
        size: 36,
        fill: '#FFFFFF',
        stroke: color,
        lineWidth: 2.2,
        opacity: 1,
        labelOpacity: 1,
        halo: false,
        labelText: truncateLabel(title, 12),
        labelPlacement: 'bottom' as const,
        labelOffsetY: 7,
        labelFill: '#0F172A',
        labelFontSize: 11.5,
        labelFontWeight: 600,
        badgeText: truncateLabel(cnType, 6),
        badgePlacement: 'top' as const,
        badgeBackgroundFill: color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 9.5
      }
    }
  })

  const edges = filteredEdges.value.map((e) => {
    const cnRel = getRelationDisplayName(e.type, props.schema)
    return {
      id: e.id,
      source: e.source,
      target: e.target,
      data: {
        raw: e,
        type: e.type
      },
      style: {
        stroke: '#CBD5E1',
        lineWidth: 1.5,
        opacity: 1,
        labelOpacity: 0.72,
        shadowBlur: 0,
        endArrow: true,
        endArrowSize: 6,
        labelText: truncateLabel(cnRel, 6),
        labelFontSize: 10,
        labelFill: '#94A3B8',
        labelBackground: true,
        labelBackgroundFill: '#FFFFFF',
        labelBackgroundOpacity: 0.78,
        labelBackgroundRadius: 4,
        labelPadding: [1, 4]
      }
    }
  })

  return { nodes, edges }
}

async function applyHighlightStates(shouldFit = true) {
  if (!graph || graph.destroyed || !graph.rendered) return
  const nodeKeySet = new Set(props.highlightNodeKeys)
  const edgeKeySet = new Set(props.highlightEdgeKeys)
  const active = nodeKeySet.size > 0 || edgeKeySet.size > 0
  const stateMap: Record<string, string[]> = {}

  const matchedNodeIds = new Set<string>()

  for (const n of filteredNodes.value) {
    if (!active) {
      stateMap[n.id] = []
    } else if (matchesHighlightNode(n, nodeKeySet)) {
      stateMap[n.id] = ['highlight']
      matchedNodeIds.add(n.id)
    } else {
      stateMap[n.id] = ['dimmed']
    }
  }

  for (const e of filteredEdges.value) {
    if (!active) {
      stateMap[e.id] = []
    } else if (
      matchesHighlightEdge(e, edgeKeySet) ||
      (matchedNodeIds.has(e.source) && matchedNodeIds.has(e.target))
    ) {
      stateMap[e.id] = ['highlight']
    } else {
      stateMap[e.id] = ['dimmed']
    }
  }

  try {
    await graph.setElementState(stateMap, false)
    if (!active) {
      graph.updateNodeData(
        filteredNodes.value.map((n) => ({
          id: n.id,
          style: { opacity: 1, labelOpacity: 1, halo: false }
        }))
      )
      graph.updateEdgeData(
        filteredEdges.value.map((e) => ({
          id: e.id,
          style: { opacity: 1, labelOpacity: 0.72, shadowBlur: 0 }
        }))
      )
      await graph.draw()
    }
    if (shouldFit) {
      await graph.fitView()
    }
  } catch {
    // ignore transient errors
  }
}

async function renderGraph() {
  if (!graph || graph.destroyed) return
  const seq = ++renderSeq
  const data = buildGraphData()
  graph.setData(data)
  await graph.render()
  if (seq !== renderSeq || !graph || graph.destroyed) return
  await applyHighlightStates(false)
  if ((data.nodes?.length ?? 0) > 0) {
    try {
      await graph.fitView()
    } catch {
      // ignore
    }
    window.setTimeout(() => {
      if (seq === renderSeq && graph && !graph.destroyed) {
        void graph.fitView().catch(() => undefined)
      }
    }, 450)
  }
}

function toggleLabel(label: string) {
  const next = new Set(props.activeLabels)
  if (next.has(label)) {
    if (next.size > 1) next.delete(label)
  } else {
    next.add(label)
  }
  emit('update:activeLabels', Array.from(next))
}

function selectAllLabels() {
  emit('update:activeLabels', [...allLabels.value])
}

async function handleSearchLocate() {
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw || !graph || graph.destroyed) return
  const matched = filteredNodes.value.find((n) => {
    const title = nodeDisplayTitle(n).toLowerCase()
    const cnType = getEntityDisplayName(n.label, props.schema).toLowerCase()
    return title.includes(kw) || cnType.includes(kw) || n.label.toLowerCase().includes(kw)
  })
  if (!matched) return
  emit('selectNode', matched)
  const stateMap: Record<string, string[]> = {}
  for (const n of filteredNodes.value) {
    stateMap[n.id] = n.id === matched.id ? ['highlight'] : ['dimmed']
  }
  for (const e of filteredEdges.value) {
    stateMap[e.id] = e.source === matched.id || e.target === matched.id ? ['highlight'] : ['dimmed']
  }
  await graph.setElementState(stateMap, true)
  try {
    await graph.focusElement(matched.id, true)
  } catch {
    await graph.fitView()
  }
}

async function switchLayout(mode: G6LayoutMode) {
  layoutMode.value = mode
  if (!graph || graph.destroyed) return
  graph.setLayout(createExploreLayout(mode))
  await graph.layout()
  await graph.fitView()
}

async function zoom(ratio: number) {
  if (!graph || graph.destroyed) return
  await graph.zoomBy(ratio)
}

async function fit() {
  if (!graph || graph.destroyed) return
  await graph.fitView()
}

onMounted(async () => {
  if (!containerRef.value) return
  const rect = containerRef.value.getBoundingClientRect()
  graph = new Graph({
    container: containerRef.value,
    width: Math.max(320, rect.width),
    height: Math.max(400, rect.height),
    autoResize: true,
    padding: 64,
    data: buildGraphData(),
    layout: createExploreLayout(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element', 'hover-activate'],
    node: {
      type: 'circle',
      state: {
        active: {
          lineWidth: 2.8,
          stroke: '#2563EB'
        },
        highlight: {
          size: 44,
          lineWidth: 3.2,
          stroke: '#2563EB',
          fill: '#EFF6FF',
          halo: true,
          haloStroke: '#2563EB',
          haloLineWidth: 12,
          haloStrokeOpacity: 0.28,
          opacity: 1,
          labelFontWeight: 700,
          labelFill: '#1E3A8A'
        },
        dimmed: {
          opacity: 0.16,
          labelOpacity: 0.18
        }
      }
    },
    edge: {
      type: 'quadratic',
      state: {
        active: {
          stroke: '#2563EB',
          lineWidth: 2.2,
          labelFill: '#1D4ED8',
          labelOpacity: 1
        },
        highlight: {
          stroke: '#2563EB',
          lineWidth: 3,
          opacity: 1,
          labelOpacity: 1,
          shadowColor: 'rgba(37, 99, 235, 0.3)',
          shadowBlur: 8,
          labelFill: '#1E40AF',
          labelFontWeight: 700
        },
        dimmed: {
          opacity: 0.14,
          labelOpacity: 0.12
        }
      }
    }
  })

  graph.on('node:click', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (!id) return
    const found = filteredNodes.value.find((n) => n.id === String(id))
    if (found) emit('selectNode', found)
  })

  graph.on('node:dblclick', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (!id) return
    const found = filteredNodes.value.find((n) => n.id === String(id))
    if (found) emit('expandNode', found)
  })

  await renderGraph()

  resizeObserver = new ResizeObserver((entries) => {
    for (const entry of entries) {
      if (graph && !graph.destroyed) {
        graph.setSize(
          Math.max(240, Math.floor(entry.contentRect.width)),
          Math.max(240, Math.floor(entry.contentRect.height))
        )
      }
    }
  })
  resizeObserver.observe(containerRef.value)
})

watch(
  () => [filteredNodes.value, filteredEdges.value, props.schema],
  () => {
    void renderGraph()
  }
)

watch(
  () => [props.highlightNodeKeys, props.highlightEdgeKeys],
  () => {
    void applyHighlightStates(true)
  },
  { deep: true }
)

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  if (graph && !graph.destroyed) {
    graph.destroy()
  }
  graph = null
})
</script>

<template>
  <div class="explore-canvas-wrap kg-canvas-surface">
    <!-- Top-Left Minimal Floating Search + Type Filter Dropdown -->
    <div class="top-left-bar">
      <div class="search-wrap">
        <el-input
          v-model="searchKeyword"
          size="small"
          clearable
          placeholder="搜索对象名称..."
          class="canvas-search"
          @keyup.enter="handleSearchLocate"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
      </div>

      <el-popover
        v-if="allLabels.length > 0"
        v-model:visible="filterPopoverVisible"
        placement="bottom-start"
        :width="240"
        trigger="click"
      >
        <template #reference>
          <button type="button" class="filter-trigger">
            <el-icon><Filter /></el-icon>
            <span>{{ filterButtonText }}</span>
            <el-icon><ArrowDown /></el-icon>
          </button>
        </template>

        <div class="filter-menu">
          <div class="fm-head">
            <span>按概念类型显示</span>
            <button type="button" class="fm-all-btn" @click="selectAllLabels">全选</button>
          </div>
          <div class="fm-list">
            <button
              v-for="label in allLabels"
              :key="label"
              type="button"
              class="fm-item"
              :class="{ active: activeLabels.includes(label) }"
              @click="toggleLabel(label)"
            >
              <span class="fm-dot" :style="{ backgroundColor: getEntityColor(label) }" />
              <span class="fm-name">{{ getEntityDisplayName(label, schema) }}</span>
              <span class="fm-count kg-mono">{{ stats.labelCounts[label] ?? 0 }}</span>
            </button>
          </div>
        </div>
      </el-popover>
    </div>

    <!-- Top-Center Soft Reset Bar when QA Highlight Active -->
    <transition name="fade-down">
      <div v-if="hasHighlights" class="highlight-reset-bar">
        <span class="hr-dot" />
        <span>{{ highlightLabel || '已聚焦本次问答关联路径' }}</span>
        <span class="hr-sep">·</span>
        <button type="button" class="hr-btn" @click="emit('resetHighlight')">
          恢复全图
        </button>
      </div>
    </transition>

    <!-- Bottom-Left Compact Chinese Stats Micro-Card -->
    <div class="stats-micro-card">
      <div class="stats-main">
        <span><strong>{{ stats.nodeCount || nodes.length }}</strong> 个对象</span>
        <span class="st-dot">·</span>
        <span><strong>{{ stats.edgeCount || edges.length }}</strong> 条关系</span>
      </div>
      <div class="stats-sub">
        {{ expandingNodeId ? '正在展开关联邻居...' : '单击看详情 · 双击展开相邻关系' }}
      </div>
    </div>

    <!-- Bottom-Right Minimal Translucent Controls -->
    <div class="bottom-right-controls">
      <div class="layout-pills">
        <button
          type="button"
          class="ctrl-pill"
          :class="{ active: layoutMode === 'force' }"
          @click="switchLayout('force')"
        >
          力导向
        </button>
        <button
          type="button"
          class="ctrl-pill"
          :class="{ active: layoutMode === 'dagre' }"
          @click="switchLayout('dagre')"
        >
          层级
        </button>
        <button
          type="button"
          class="ctrl-pill"
          :class="{ active: layoutMode === 'circular' }"
          @click="switchLayout('circular')"
        >
          环形
        </button>
      </div>
      <span class="ctrl-sep" />
      <button type="button" class="ctrl-icon" title="放大" @click="zoom(1.18)">
        <el-icon><ZoomIn /></el-icon>
      </button>
      <button type="button" class="ctrl-icon" title="缩小" @click="zoom(0.85)">
        <el-icon><ZoomOut /></el-icon>
      </button>
      <button type="button" class="ctrl-icon" title="适应视图" @click="fit">
        <el-icon><FullScreen /></el-icon>
      </button>
      <button type="button" class="ctrl-icon" title="刷新图谱" @click="emit('refresh')">
        <el-icon><Refresh /></el-icon>
      </button>
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="nodes.length === 0" class="canvas-empty">
      <div class="empty-box">
        <div class="empty-title">当前项目还没有写入知识图谱</div>
        <div class="empty-sub">请先完成「导入文档 → 确认结构 → 核对数据」，确认无误后写入图谱即可在此探索</div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.explore-canvas-wrap {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  border-radius: 12px;
  border: 1px solid var(--kg-border);
}

.g6-host {
  width: 100%;
  height: 100%;
}

/* Top-Left Search + Filter Dropdown */
.top-left-bar {
  position: absolute;
  top: 14px;
  left: 14px;
  z-index: 12;
  display: flex;
  align-items: center;
  gap: 8px;
}

.search-wrap {
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(8px);
  border-radius: 9px;
  padding: 2px;
  box-shadow: var(--kg-shadow-sm);
}

.canvas-search {
  width: 196px;
}

.filter-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 11px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(8px);
  color: var(--kg-text-primary);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  box-shadow: var(--kg-shadow-sm);
  transition: all 0.14s ease;
  font-family: inherit;
}

.filter-trigger:hover {
  border-color: var(--kg-primary);
  color: var(--kg-primary);
}

.filter-menu {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.fm-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
  padding-bottom: 6px;
  border-bottom: 1px solid var(--kg-border);
}

.fm-all-btn {
  border: none;
  background: transparent;
  color: var(--kg-primary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.fm-list {
  display: flex;
  flex-direction: column;
  gap: 3px;
  max-height: 260px;
  overflow-y: auto;
}

.fm-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 7px;
  border: none;
  background: transparent;
  color: var(--kg-text-muted);
  font-size: 12.5px;
  cursor: pointer;
  text-align: left;
  transition: background 0.14s ease;
  font-family: inherit;
}

.fm-item:hover {
  background: #f8fafc;
}

.fm-item.active {
  background: #eff6ff;
  color: var(--kg-text-primary);
  font-weight: 500;
}

.fm-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  flex-shrink: 0;
  opacity: 0.35;
}

.fm-item.active .fm-dot {
  opacity: 1;
}

.fm-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fm-count {
  font-size: 11px;
  color: var(--kg-text-muted);
}

/* Top-Center Highlight Reset Pill */
.highlight-reset-bar {
  position: absolute;
  top: 14px;
  right: 14px;
  z-index: 12;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  background: rgba(239, 246, 255, 0.96);
  border: 1px solid #bfdbfe;
  color: #1e40af;
  font-size: 12px;
  font-weight: 500;
  box-shadow: var(--kg-shadow-sm);
}

.hr-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: var(--kg-primary);
}

.hr-sep {
  color: #93c5fd;
}

.hr-btn {
  border: none;
  background: transparent;
  padding: 0;
  color: var(--kg-primary);
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
}

.hr-btn:hover {
  text-decoration: underline;
}

/* Bottom-Left Compact Micro Card */
.stats-micro-card {
  position: absolute;
  left: 14px;
  bottom: 14px;
  z-index: 11;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(8px);
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 7px 12px;
  box-shadow: var(--kg-shadow-sm);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stats-main {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--kg-text-secondary);
}

.stats-main strong {
  color: var(--kg-text-primary);
  font-weight: 700;
}

.st-dot {
  color: #cbd5e1;
}

.stats-sub {
  font-size: 11px;
  color: var(--kg-text-muted);
}

/* Bottom-Right Floating Controls */
.bottom-right-controls {
  position: absolute;
  right: 14px;
  bottom: 14px;
  z-index: 11;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 6px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(8px);
  border: 1px solid var(--kg-border);
  box-shadow: var(--kg-shadow-sm);
}

.layout-pills {
  display: inline-flex;
  gap: 2px;
}

.ctrl-pill {
  border: none;
  background: transparent;
  padding: 4px 8px;
  border-radius: 6px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  cursor: pointer;
  transition: all 0.14s ease;
}

.ctrl-pill:hover {
  background: #f1f5f9;
  color: var(--kg-text-primary);
}

.ctrl-pill.active {
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
  font-weight: 600;
}

.ctrl-sep {
  width: 1px;
  height: 16px;
  background: var(--kg-border);
  margin: 0 3px;
}

.ctrl-icon {
  width: 28px;
  height: 28px;
  border: none;
  background: transparent;
  border-radius: 6px;
  color: var(--kg-text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.ctrl-icon:hover {
  background: #f1f5f9;
  color: var(--kg-text-primary);
}

.canvas-empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  pointer-events: none;
}

.empty-box {
  text-align: center;
  background: rgba(255, 255, 255, 0.95);
  border: 1px solid var(--kg-border);
  border-radius: 14px;
  padding: 24px 32px;
  max-width: 400px;
}

.empty-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.empty-sub {
  margin-top: 8px;
  font-size: 13px;
  color: var(--kg-text-secondary);
  line-height: 1.6;
}

.fade-down-enter-active,
.fade-down-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.fade-down-enter-from,
.fade-down-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}
</style>
