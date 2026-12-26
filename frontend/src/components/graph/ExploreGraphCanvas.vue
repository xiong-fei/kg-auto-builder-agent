<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent } from '@antv/g6'
import { FullScreen, Refresh, Search, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { GraphEdge, GraphNode } from '@/types/kg'
import { getEntityColor } from '@/constants/theme'
import { createLayoutConfig, truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

const props = defineProps<{
  nodes: GraphNode[]
  edges: GraphEdge[]
  activeLabels: string[]
  highlightNodeKeys: string[]
  highlightEdgeKeys: string[]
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

function nodeDisplayTitle(node: GraphNode): string {
  return (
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
  if (node.primaryKey && keys.has(node.primaryKey)) return true
  const propName = String(node.properties?.name ?? '')
  if (propName && keys.has(propName)) return true
  if (node.label && node.primaryKey && keys.has(`${node.label}:${node.primaryKey}`)) return true
  return false
}

function matchesHighlightEdge(edge: GraphEdge, keys: Set<string>): boolean {
  if (keys.has(edge.id)) return true
  if (edge.key && keys.has(edge.key)) return true
  return false
}

function buildGraphData(): GraphData {
  const nodes = filteredNodes.value.map((n) => {
    const color = getEntityColor(n.label)
    const title = nodeDisplayTitle(n)
    return {
      id: n.id,
      data: {
        raw: n,
        label: n.label,
        title
      },
      style: {
        size: 38,
        fill: '#FFFFFF',
        stroke: color,
        lineWidth: 2.4,
        opacity: 1,
        labelOpacity: 1,
        halo: false,
        labelText: truncateLabel(title, 14),
        labelPlacement: 'bottom' as const,
        labelOffsetY: 6,
        labelFill: '#0F172A',
        labelFontSize: 11,
        labelFontWeight: 600,
        badgeText: n.label,
        badgePlacement: 'top' as const,
        badgeBackgroundFill: color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 9
      }
    }
  })

  const edges = filteredEdges.value.map((e) => ({
    id: e.id,
    source: e.source,
    target: e.target,
    data: {
      raw: e,
      type: e.type
    },
    style: {
      stroke: '#94A3B8',
      lineWidth: 1.6,
      opacity: 1,
      labelOpacity: 1,
      shadowBlur: 0,
      endArrow: true,
      endArrowSize: 7,
      labelText: e.type,
      labelFontSize: 10,
      labelFill: '#475569',
      labelBackground: true,
      labelBackgroundFill: '#FFFFFF',
      labelBackgroundOpacity: 0.88,
      labelBackgroundRadius: 4,
      labelPadding: [1, 5]
    }
  }))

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
      (edgeKeySet.size === 0 && matchedNodeIds.has(e.source) && matchedNodeIds.has(e.target))
    ) {
      stateMap[e.id] = ['highlight']
    } else {
      stateMap[e.id] = ['dimmed']
    }
  }

  try {
    await graph.setElementState(stateMap, false)
    if (!active) {
      // P1-2: 强制还原所有节点与边的默认不透明度，彻底清除 G6 v5 dimmed 残影
      graph.updateNodeData(
        filteredNodes.value.map((n) => ({
          id: n.id,
          style: { opacity: 1, labelOpacity: 1, halo: false }
        }))
      )
      graph.updateEdgeData(
        filteredEdges.value.map((e) => ({
          id: e.id,
          style: { opacity: 1, labelOpacity: 1, shadowBlur: 0 }
        }))
      )
      await graph.draw()
    }
    if (shouldFit) {
      await graph.fitView()
    }
  } catch {
    // Ignore transient errors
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

async function handleSearchLocate() {
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw || !graph || graph.destroyed) return
  const matched = filteredNodes.value.find((n) => {
    const title = nodeDisplayTitle(n).toLowerCase()
    return title.includes(kw) || n.label.toLowerCase().includes(kw) || n.id.toLowerCase().includes(kw)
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
  graph.setLayout(createLayoutConfig(mode))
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
    padding: 48,
    data: buildGraphData(),
    layout: createLayoutConfig(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
    node: {
      type: 'circle',
      state: {
        highlight: {
          size: 46,
          lineWidth: 3.5,
          stroke: '#7C3AED',
          fill: '#F5F3FF',
          halo: true,
          haloStroke: '#7C3AED',
          haloLineWidth: 14,
          haloStrokeOpacity: 0.35,
          opacity: 1,
          labelFontWeight: 700,
          labelFill: '#4C1D95'
        },
        dimmed: {
          opacity: 0.18,
          labelOpacity: 0.2
        }
      }
    },
    edge: {
      type: 'quadratic',
      state: {
        highlight: {
          stroke: '#7C3AED',
          lineWidth: 3.2,
          opacity: 1,
          labelOpacity: 1,
          shadowColor: 'rgba(124, 58, 237, 0.45)',
          shadowBlur: 10,
          labelFill: '#5B21B6',
          labelFontWeight: 700
        },
        dimmed: {
          opacity: 0.18,
          labelOpacity: 0.2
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
  () => [filteredNodes.value, filteredEdges.value],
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
    <!-- Top Floating Bar -->
    <div class="top-controls">
      <div class="search-box">
        <el-input
          v-model="searchKeyword"
          size="small"
          clearable
          placeholder="搜索实体名称或类型定位..."
          style="width: 220px"
          @keyup.enter="handleSearchLocate"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-button size="small" type="primary" plain @click="handleSearchLocate">定位</el-button>
      </div>

      <div class="right-controls">
        <el-button
          v-if="hasHighlights"
          size="small"
          type="primary"
          @click="emit('resetHighlight')"
        >
          ✨ 恢复全图
        </el-button>

        <el-button-group size="small">
          <el-button :type="layoutMode === 'force' ? 'primary' : 'default'" @click="switchLayout('force')">
            力导向
          </el-button>
          <el-button :type="layoutMode === 'dagre' ? 'primary' : 'default'" @click="switchLayout('dagre')">
            层级
          </el-button>
          <el-button :type="layoutMode === 'circular' ? 'primary' : 'default'" @click="switchLayout('circular')">
            环形
          </el-button>
        </el-button-group>

        <el-button size="small" :icon="ZoomIn" title="放大" @click="zoom(1.18)" />
        <el-button size="small" :icon="ZoomOut" title="缩小" @click="zoom(0.85)" />
        <el-button size="small" :icon="FullScreen" title="适应视图" @click="fit" />
        <el-button size="small" :icon="Refresh" title="刷新 Neo4j 图谱" @click="emit('refresh')" />
      </div>
    </div>

    <!-- Label Filter Pills -->
    <div v-if="allLabels.length > 0" class="label-pills">
      <button
        v-for="label in allLabels"
        :key="label"
        type="button"
        class="label-pill"
        :class="{ active: activeLabels.includes(label) }"
        :style="{ '--pill-color': getEntityColor(label) }"
        @click="toggleLabel(label)"
      >
        <span class="pill-dot" />
        <span>{{ label }}</span>
        <span class="pill-count kg-mono">{{ stats.labelCounts[label] ?? '' }}</span>
      </button>
    </div>

    <!-- Bottom-Left Graph Stats Micro Card -->
    <div class="stats-micro-card">
      <div class="stats-row">
        <span>Neo4j 节点 <strong class="kg-mono">{{ stats.nodeCount || nodes.length }}</strong></span>
        <span>关系边 <strong class="kg-mono">{{ stats.edgeCount || edges.length }}</strong></span>
        <span>当前显示 <strong class="kg-mono">{{ filteredNodes.length }}</strong></span>
      </div>
      <div class="stats-tip">
        {{ expandingNodeId ? '⏳ 正在从 Neo4j 扩展邻接子图...' : '单击节点查看属性 · 双击节点展开 1~2 跳邻居' }}
      </div>
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="nodes.length === 0" class="canvas-empty">
      <div class="empty-box">
        <div class="empty-emoji">🕸️</div>
        <div class="empty-title">当前项目 Neo4j 图谱尚未入库数据</div>
        <div class="empty-sub">请先完成 Step 1~3 建模、核对并幂等导入 Neo4j，或点击右上角刷新按钮同步</div>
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

.top-controls {
  position: absolute;
  top: 12px;
  left: 12px;
  right: 12px;
  z-index: 12;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  pointer-events: none;
}

.search-box,
.right-controls {
  pointer-events: auto;
  display: flex;
  align-items: center;
  gap: 6px;
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(6px);
  padding: 4px 6px;
  border-radius: 9px;
  border: 1px solid var(--kg-border);
  box-shadow: var(--kg-shadow-sm);
}

.label-pills {
  position: absolute;
  top: 56px;
  left: 12px;
  right: 12px;
  z-index: 11;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  pointer-events: none;
}

.label-pill {
  pointer-events: auto;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: 999px;
  border: 1px solid var(--kg-border);
  background: rgba(255, 255, 255, 0.92);
  color: var(--kg-text-muted);
  font-size: 11px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
}

.label-pill.active {
  border-color: var(--pill-color);
  color: var(--kg-text-primary);
  background: #ffffff;
  font-weight: 600;
  box-shadow: var(--kg-shadow-sm);
}

.pill-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: var(--pill-color);
  opacity: 0.35;
}

.label-pill.active .pill-dot {
  opacity: 1;
}

.pill-count {
  font-size: 10px;
  color: var(--kg-text-muted);
}

.stats-micro-card {
  position: absolute;
  left: 12px;
  bottom: 12px;
  z-index: 11;
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(6px);
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 8px 12px;
  box-shadow: var(--kg-shadow-sm);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.stats-row {
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: 12px;
  color: var(--kg-text-secondary);
}

.stats-row strong {
  color: var(--kg-primary);
  margin-left: 3px;
}

.stats-tip {
  font-size: 11px;
  color: var(--kg-text-muted);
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
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid var(--kg-border);
  border-radius: 14px;
  padding: 24px 32px;
  max-width: 420px;
}

.empty-emoji {
  font-size: 32px;
  margin-bottom: 8px;
}

.empty-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.empty-sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}
</style>
