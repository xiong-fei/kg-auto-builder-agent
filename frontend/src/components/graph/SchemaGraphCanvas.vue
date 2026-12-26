<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent, type LayoutOptions } from '@antv/g6'
import { FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { EntityTypeDef, KgSchema, RelationTypeDef } from '@/types/kg'
import {
  getEntityColor,
  getEntityDisplayName,
  getRelationDisplayName
} from '@/constants/theme'
import { truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

function createSchemaLayout(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 74,
      ranksep: 148
    }
  }
  if (mode === 'circular') {
    return {
      type: 'circular',
      radius: 265
    }
  }
  return {
    type: 'd3-force',
    preventOverlap: true,
    nodeSize: 160,
    collide: {
      radius: 92,
      strength: 1
    },
    link: {
      distance: 225
    },
    manyBody: {
      strength: -760
    },
    x: { strength: 0.08 },
    y: { strength: 0.08 }
  }
}

export interface SchemaSelection {
  kind: 'ENTITY' | 'RELATION'
  key: string
}

const props = defineProps<{
  schema: KgSchema
  selected: SchemaSelection | null
  errorKeys?: Set<string>
  warningKeys?: Set<string>
}>()

const emit = defineEmits<{
  select: [selection: SchemaSelection | null]
}>()

const containerRef = ref<HTMLElement | null>(null)
const layoutMode = ref<G6LayoutMode>('force')
let graph: Graph | null = null
let resizeObserver: ResizeObserver | null = null
let renderSeq = 0

function isNeedsConfirm(item: EntityTypeDef | RelationTypeDef): boolean {
  return Boolean((item.inferredByCommonsense || item.grounded === false) && !item.userConfirmed)
}

function relationKey(rel: RelationTypeDef, index: number): string {
  return `${rel.sourceLabel}__${rel.type}__${rel.targetLabel}__${index}`
}

function buildGraphData(): GraphData {
  const entityLabels = new Set(props.schema.entityTypes.map((e) => e.label))
  const nodes = props.schema.entityTypes.map((ent) => {
    const color = getEntityColor(ent.label)
    const needsConfirm = isNeedsConfirm(ent)
    const hasErr = props.errorKeys?.has(`ENTITY:${ent.label}`)
    const hasWarn = props.warningKeys?.has(`ENTITY:${ent.label}`)
    const chineseName = getEntityDisplayName(ent.label, props.schema)
    const propCount = ent.properties?.length ?? 0

    return {
      id: ent.label,
      data: {
        kind: 'ENTITY',
        label: ent.label,
        displayName: chineseName,
        primaryKey: ent.primaryKey,
        propCount,
        needsConfirm,
        hasErr
      },
      style: {
        size: [132, 46] as [number, number],
        fill: hasErr ? '#FEF2F2' : needsConfirm ? '#FFFBEB' : '#FFFFFF',
        stroke: hasErr ? '#DC2626' : needsConfirm || hasWarn ? '#D97706' : color,
        lineWidth: hasErr || needsConfirm ? 2 : 1.6,
        lineDash: needsConfirm ? [5, 4] : undefined,
        radius: 10,
        labelText: truncateLabel(chineseName, 10),
        labelPlacement: 'center' as const,
        labelFill: '#0F172A',
        labelFontSize: 13,
        labelFontWeight: 600,
        badgeText: needsConfirm ? '待确认' : `${propCount}项属性`,
        badgePlacement: 'top-right' as const,
        badgeBackgroundFill: hasErr ? '#DC2626' : needsConfirm ? '#D97706' : color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 10
      }
    }
  })

  const edges = props.schema.relationTypes
    .filter((rel) => entityLabels.has(rel.sourceLabel) && entityLabels.has(rel.targetLabel))
    .map((rel, idx) => {
      const id = relationKey(rel, idx)
      const needsConfirm = isNeedsConfirm(rel)
      const hasErr = props.errorKeys?.has(`RELATION:${rel.type}`)
      const chineseRel = getRelationDisplayName(rel.type, props.schema)
      return {
        id,
        source: rel.sourceLabel,
        target: rel.targetLabel,
        data: {
          kind: 'RELATION',
          relType: rel.type,
          relIndex: idx,
          needsConfirm
        },
        style: {
          stroke: hasErr ? '#DC2626' : needsConfirm ? '#D97706' : '#94A3B8',
          lineWidth: 1.6,
          lineDash: needsConfirm ? [5, 4] : undefined,
          endArrow: true,
          endArrowSize: 6,
          labelText: truncateLabel(chineseRel, 8),
          labelFontSize: 11,
          labelFill: hasErr ? '#DC2626' : needsConfirm ? '#B45309' : '#475569',
          labelBackground: true,
          labelBackgroundFill: '#FFFFFF',
          labelBackgroundOpacity: 0.92,
          labelBackgroundRadius: 4,
          labelPadding: [2, 6]
        }
      }
    })

  return { nodes, edges }
}

async function applySelectionState() {
  if (!graph || graph.destroyed || !graph.rendered) return
  const data = graph.getData()
  const stateMap: Record<string, string[]> = {}
  const sel = props.selected

  for (const n of data.nodes ?? []) {
    const isSel = sel?.kind === 'ENTITY' && sel.key === String(n.id)
    stateMap[String(n.id)] = isSel ? ['selected'] : []
  }
  for (const e of data.edges ?? []) {
    const relType = String((e.data as Record<string, unknown> | undefined)?.relType ?? '')
    const isSel =
      sel?.kind === 'RELATION' && (sel.key === String(e.id) || sel.key === relType)
    stateMap[String(e.id)] = isSel ? ['selected'] : []
  }
  try {
    await graph.setElementState(stateMap, false)
  } catch {
    // ignore transient state errors
  }
}

async function renderSchemaGraph() {
  if (!graph || graph.destroyed) return
  const seq = ++renderSeq
  const data = buildGraphData()
  graph.setData(data)
  await graph.render()
  if (seq !== renderSeq || !graph || graph.destroyed) return
  await applySelectionState()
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
    }, 360)
  }
}

async function switchLayout(mode: G6LayoutMode) {
  layoutMode.value = mode
  if (!graph || graph.destroyed) return
  graph.setLayout(createSchemaLayout(mode))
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
    height: Math.max(300, rect.height),
    autoResize: true,
    padding: 56,
    data: buildGraphData(),
    layout: createSchemaLayout(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
    node: {
      type: 'rect',
      state: {
        selected: {
          lineWidth: 2.8,
          stroke: '#2563EB',
          shadowColor: 'rgba(37, 99, 235, 0.25)',
          shadowBlur: 14,
          fill: '#EFF6FF'
        }
      }
    },
    edge: {
      type: 'quadratic',
      state: {
        selected: {
          stroke: '#2563EB',
          lineWidth: 2.8,
          labelFill: '#1D4ED8',
          labelFontWeight: 600
        }
      }
    }
  })

  graph.on('node:click', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (id) {
      emit('select', { kind: 'ENTITY', key: String(id) })
    }
  })

  graph.on('edge:click', (evt: IElementEvent) => {
    const id = evt.target?.id
    if (id && graph) {
      const edgeDatum = graph.getEdgeData(id)
      const relType = String((edgeDatum?.data as Record<string, unknown> | undefined)?.relType ?? id)
      emit('select', { kind: 'RELATION', key: relType })
    }
  })

  graph.on('canvas:click', () => {
    emit('select', null)
  })

  await renderSchemaGraph()

  resizeObserver = new ResizeObserver((entries) => {
    for (const entry of entries) {
      if (graph && !graph.destroyed) {
        const w = Math.max(240, Math.floor(entry.contentRect.width))
        const h = Math.max(240, Math.floor(entry.contentRect.height))
        graph.setSize(w, h)
      }
    }
  })
  resizeObserver.observe(containerRef.value)
})

watch(
  () => [props.schema, props.errorKeys, props.warningKeys],
  () => {
    void renderSchemaGraph()
  },
  { deep: true }
)

watch(
  () => props.selected,
  () => {
    void applySelectionState()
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
  <div class="schema-canvas-wrap kg-canvas-surface">
    <!-- Minimal Bottom-Left Legend -->
    <div class="canvas-legend">
      <span class="leg-item"><i class="sw solid" /> 原文提炼</span>
      <span class="leg-item"><i class="sw dashed" /> 常识补充（待确认）</span>
      <span class="leg-item"><i class="sw err" /> 需修正</span>
    </div>

    <!-- Bottom-Right Floating Layout & Zoom Controls -->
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
      <button type="button" class="ctrl-icon" title="适应画布" @click="fit">
        <el-icon><FullScreen /></el-icon>
      </button>
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="schema.entityTypes.length === 0" class="canvas-empty">
      暂无概念结构，可先在「导入文档」分析文档，或点击左侧「新增」手工定义
    </div>
  </div>
</template>

<style scoped>
.schema-canvas-wrap {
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

.canvas-legend {
  position: absolute;
  bottom: 14px;
  left: 14px;
  z-index: 10;
  display: inline-flex;
  align-items: center;
  gap: 14px;
  padding: 6px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(6px);
  border: 1px solid var(--kg-border);
  font-size: 11.5px;
  color: var(--kg-text-secondary);
  pointer-events: none;
}

.leg-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.sw {
  display: inline-block;
  width: 14px;
  height: 9px;
  border-radius: 3px;
}

.sw.solid {
  border: 1.8px solid #2563eb;
  background: #ffffff;
}

.sw.dashed {
  border: 1.8px dashed #d97706;
  background: #fffbeb;
}

.sw.err {
  border: 1.8px solid #dc2626;
  background: #fef2f2;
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
  transition: all 0.14s ease;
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
  font-size: 13.5px;
  pointer-events: none;
}
</style>
