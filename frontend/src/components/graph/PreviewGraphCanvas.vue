<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent } from '@antv/g6'
import { FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { PreviewGraphEdge, PreviewGraphNode, ReviewState } from '@/types/kg'
import { REVIEW_STATE_META, REVIEW_STATE_ORDER } from '@/constants/theme'
import { createLayoutConfig, truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

const props = defineProps<{
  nodes: PreviewGraphNode[]
  edges: PreviewGraphEdge[]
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
    const symbolPrefix =
      n.reviewState === 'DERIVED'
        ? '✦ '
        : n.reviewState === 'ERROR'
          ? '! '
          : n.reviewState === 'MISSING_ENDPOINT'
            ? '? '
            : ''
    return {
      id: n.id,
      data: {
        recordId: n.recordId,
        reviewState: n.reviewState,
        label: n.label,
        primaryKey: n.primaryKey
      },
      style: {
        size: n.reviewState === 'CONFLICT' ? 42 : 36,
        fill: meta.bg,
        stroke: meta.color,
        lineWidth: n.reviewState === 'CONFLICT' ? 3 : 2,
        lineDash: meta.dashed ? [5, 4] : undefined,
        opacity: meta.opacity,
        halo: n.reviewState === 'CONFLICT',
        haloStroke: '#F59E0B',
        haloLineWidth: 8,
        haloStrokeOpacity: 0.28,
        labelText: `${symbolPrefix}${truncateLabel(n.displayName || n.primaryKey, 14)}`,
        labelPlacement: 'bottom' as const,
        labelOffsetY: 6,
        labelFill: '#0F172A',
        labelFontSize: 11,
        labelFontWeight: 600,
        badgeText: n.label,
        badgePlacement: 'top' as const,
        badgeBackgroundFill: meta.color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 9
      }
    }
  })

  const edges = props.edges
    .filter((e) => nodeIds.has(e.source) && nodeIds.has(e.target))
    .map((e) => {
      const meta = getMeta(e.reviewState)
      const symbolPrefix =
        e.reviewState === 'DERIVED'
          ? '✦ '
          : e.reviewState === 'ERROR'
            ? '! '
            : e.reviewState === 'MISSING_ENDPOINT'
              ? '? '
              : ''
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
          stroke: meta.color,
          lineWidth: e.reviewState === 'CONFLICT' || e.reviewState === 'ERROR' ? 2.4 : 1.7,
          lineDash: meta.dashed || e.reviewState === 'DERIVED' ? [5, 4] : undefined,
          opacity: meta.opacity,
          endArrow: true,
          endArrowSize: 7,
          labelText: `${symbolPrefix}${e.type}`,
          labelFontSize: 10,
          labelFill: meta.color,
          labelBackground: true,
          labelBackgroundFill: '#FFFFFF',
          labelBackgroundOpacity: 0.88,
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
    width: Math.max(300, rect.width),
    height: Math.max(360, rect.height),
    autoResize: true,
    padding: 40,
    data: buildGraphData(),
    layout: createLayoutConfig(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
    node: {
      type: 'circle',
      state: {
        selected: {
          lineWidth: 3.5,
          halo: true,
          haloStroke: '#2563EB',
          haloLineWidth: 10,
          haloStrokeOpacity: 0.35
        }
      }
    },
    edge: {
      type: 'quadratic',
      state: {
        selected: {
          lineWidth: 3.2,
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
  () => [props.nodes, props.edges],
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
    <div class="canvas-toolbar">
      <el-button-group size="small">
        <el-button :type="layoutMode === 'force' ? 'primary' : 'default'" @click="switchLayout('force')">
          力导向
        </el-button>
        <el-button :type="layoutMode === 'dagre' ? 'primary' : 'default'" @click="switchLayout('dagre')">
          层级 Dagre
        </el-button>
        <el-button :type="layoutMode === 'circular' ? 'primary' : 'default'" @click="switchLayout('circular')">
          环形
        </el-button>
      </el-button-group>

      <div class="zoom-group">
        <el-button size="small" :icon="ZoomIn" @click="zoom(1.18)" />
        <el-button size="small" :icon="ZoomOut" @click="zoom(0.85)" />
        <el-button size="small" :icon="FullScreen" @click="fit" />
      </div>
    </div>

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
        {{ REVIEW_STATE_META[state].symbol }} {{ REVIEW_STATE_META[state].label }}
      </span>
      <span class="click-hint">点击任意节点或边可滑出右侧核对抽屉</span>
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="nodes.length === 0" class="canvas-empty">
      当前暂无候选图谱数据，请先执行阶段 2 批量抽取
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
  border: 1px solid var(--kg-border);
  overflow: hidden;
}

.g6-host {
  width: 100%;
  height: 100%;
}

.canvas-toolbar {
  position: absolute;
  top: 12px;
  left: 12px;
  right: 12px;
  z-index: 10;
  display: flex;
  justify-content: space-between;
  pointer-events: none;
}

.canvas-toolbar > * {
  pointer-events: auto;
  background: rgba(255, 255, 255, 0.92);
  padding: 3px;
  border-radius: 8px;
  box-shadow: var(--kg-shadow-sm);
}

.zoom-group {
  display: flex;
  gap: 4px;
}

.state-legend {
  position: absolute;
  bottom: 12px;
  left: 12px;
  right: 12px;
  z-index: 10;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid var(--kg-border);
  pointer-events: none;
}

.state-chip {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.click-hint {
  margin-left: auto;
  font-size: 11px;
  color: var(--kg-text-muted);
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
