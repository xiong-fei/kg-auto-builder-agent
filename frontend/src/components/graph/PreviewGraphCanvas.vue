<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent, type LayoutOptions } from '@antv/g6'
import { FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { KgSchema, PreviewGraphEdge, PreviewGraphNode, ReviewState } from '@/types/kg'
import {
  getEntityDisplayName,
  getRelationDisplayName,
  REVIEW_STATE_META,
  REVIEW_STATE_ORDER
} from '@/constants/theme'
import { truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

function createPreviewLayout(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 74,
      ranksep: 144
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
    nodeSize: 100,
    collide: {
      radius: 68,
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
  nodes: PreviewGraphNode[]
  edges: PreviewGraphEdge[]
  schema?: KgSchema | null
  selectedRecordId?: number | null
}>()

const emit = defineEmits<{
  selectRecord: [payload: { recordId?: number; kind: 'ENTITY' | 'RELATIONSHIP'; elementId: string }]
}>()

const containerRef = ref<HTMLElement | null>(null)
const layoutMode = ref<G6LayoutMode>('force')
let graph: Graph | null = null
let resizeObserver: ResizeObserver | null = null
let renderSeq = 0

function getMeta(state?: ReviewState) {
  return REVIEW_STATE_META[state || 'READY'] || REVIEW_STATE_META.READY
}

function buildGraphData(): GraphData {
  const nodeIds = new Set(props.nodes.map((n) => n.id))
  const nodes = props.nodes.map((n) => {
    const meta = getMeta(n.reviewState)
    const cnType = getEntityDisplayName(n.label, props.schema)
    return {
      id: n.id,
      data: {
        recordId: n.recordId,
        reviewState: n.reviewState,
        label: n.label,
        primaryKey: n.primaryKey
      },
      style: {
        size: n.reviewState === 'CONFLICT' ? 40 : 34,
        fill: meta.bg,
        stroke: meta.color,
        lineWidth: n.reviewState === 'CONFLICT' ? 2.6 : 1.8,
        lineDash: meta.dashed ? [5, 4] : undefined,
        opacity: meta.opacity,
        halo: n.reviewState === 'CONFLICT',
        haloStroke: '#F59E0B',
        haloLineWidth: 8,
        haloStrokeOpacity: 0.25,
        labelText: truncateLabel(n.displayName || n.primaryKey, 12),
        labelPlacement: 'bottom' as const,
        labelOffsetY: 7,
        labelFill: '#0F172A',
        labelFontSize: 11.5,
        labelFontWeight: 600,
        badgeText: truncateLabel(cnType, 6),
        badgePlacement: 'top' as const,
        badgeBackgroundFill: meta.color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 9.5
      }
    }
  })

  const edges = props.edges
    .filter((e) => nodeIds.has(e.source) && nodeIds.has(e.target))
    .map((e) => {
      const meta = getMeta(e.reviewState)
      const cnRel = getRelationDisplayName(e.type, props.schema)
      const isIssue =
        e.reviewState === 'CONFLICT' ||
        e.reviewState === 'ERROR' ||
        e.reviewState === 'MISSING_ENDPOINT'
      return {
        id: e.id,
        source: e.source,
        target: e.target,
        data: {
          recordId: e.recordId,
          reviewState: e.reviewState,
          type: e.type
        },
        style: {
          stroke: isIssue ? meta.color : '#94A3B8',
          lineWidth: isIssue ? 2.2 : 1.5,
          lineDash: meta.dashed || e.reviewState === 'DERIVED' ? [5, 4] : undefined,
          opacity: meta.opacity,
          endArrow: true,
          endArrowSize: 6,
          labelText: truncateLabel(cnRel, 6),
          labelFontSize: 10.5,
          labelFill: isIssue ? meta.color : '#64748B',
          labelBackground: true,
          labelBackgroundFill: '#FFFFFF',
          labelBackgroundOpacity: 0.9,
          labelBackgroundRadius: 4,
          labelPadding: [1, 5]
        }
      }
    })

  return { nodes, edges }
}

async function renderGraph() {
  if (!graph || graph.destroyed) return
  const seq = ++renderSeq
  const data = buildGraphData()
  graph.setData(data)
  await graph.render()
  if (seq !== renderSeq || !graph || graph.destroyed) return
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
    }, 420)
  }
}

async function switchLayout(mode: G6LayoutMode) {
  layoutMode.value = mode
  if (!graph || graph.destroyed) return
  graph.setLayout(createPreviewLayout(mode))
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
    width: Math.max(300, rect.width),
    height: Math.max(360, rect.height),
    autoResize: true,
    padding: 60,
    data: buildGraphData(),
    layout: createPreviewLayout(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
    node: {
      type: 'circle',
      state: {
        selected: {
          lineWidth: 3.2,
          halo: true,
          haloStroke: '#2563EB',
          haloLineWidth: 10,
          haloStrokeOpacity: 0.3
        }
      }
    },
    edge: {
      type: 'quadratic',
      state: {
        selected: {
          lineWidth: 2.8,
          stroke: '#2563EB'
        }
      }
    }
  })

  graph.on('node:click', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (!id || !graph) return
    const datum = graph.getNodeData(id)
    const recordId = (datum?.data as Record<string, unknown> | undefined)?.recordId as
      | number
      | undefined
    emit('selectRecord', { recordId, kind: 'ENTITY', elementId: String(id) })
  })

  graph.on('edge:click', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (!id || !graph) return
    const datum = graph.getEdgeData(id)
    const recordId = (datum?.data as Record<string, unknown> | undefined)?.recordId as
      | number
      | undefined
    emit('selectRecord', { recordId, kind: 'RELATIONSHIP', elementId: String(id) })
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
  () => [props.nodes, props.edges, props.schema],
  () => {
    void renderGraph()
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
  <div class="preview-canvas-wrap kg-canvas-surface">
    <div class="state-legend">
      <span
        v-for="state in REVIEW_STATE_ORDER"
        :key="state"
        class="state-chip"
        :style="{
          color: REVIEW_STATE_META[state].color,
          backgroundColor: REVIEW_STATE_META[state].bg,
          borderColor: REVIEW_STATE_META[state].border
        }"
      >
        {{ REVIEW_STATE_META[state].shortLabel }}
      </span>
    </div>

    <div class="canvas-controls">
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
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="nodes.length === 0" class="canvas-empty">
      当前暂无候选图谱数据
    </div>
  </div>
</template>

<style scoped>
.preview-canvas-wrap {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 440px;
  border-radius: 10px;
  overflow: hidden;
}

.g6-host {
  width: 100%;
  height: 100%;
}

.state-legend {
  position: absolute;
  bottom: 14px;
  left: 14px;
  z-index: 10;
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(6px);
  border: 1px solid var(--kg-border);
  pointer-events: none;
}

.state-chip {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.canvas-controls {
  position: absolute;
  bottom: 14px;
  right: 14px;
  z-index: 10;
  display: inline-flex;
  align-items: center;
  gap: 4px;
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
  padding: 4px 9px;
  border-radius: 6px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  cursor: pointer;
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
  color: var(--kg-text-muted);
  font-size: 13px;
}
</style>
