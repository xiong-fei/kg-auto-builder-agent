<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph, type GraphData, type IElementEvent, type LayoutOptions } from '@antv/g6'
import { FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { EntityTypeDef, KgSchema, RelationTypeDef } from '@/types/kg'
import { getEntityColor } from '@/constants/theme'
import { truncateLabel, type G6LayoutMode } from '@/utils/g6Theme'

function createSchemaLayout(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 68,
      ranksep: 132
    }
  }
  if (mode === 'circular') {
    return {
      type: 'circular',
      radius: 250
    }
  }
  return {
    type: 'd3-force',
    preventOverlap: true,
    nodeSize: 170,
    collide: {
      radius: 96,
      strength: 1
    },
    link: {
      distance: 230
    },
    manyBody: {
      strength: -820
    }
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

function isUngrounded(item: EntityTypeDef | RelationTypeDef): boolean {
  return item.grounded === false && !item.userConfirmed
}

function relationKey(rel: RelationTypeDef, index: number): string {
  return `${rel.sourceLabel}__${rel.type}__${rel.targetLabel}__${index}`
}

function buildGraphData(): GraphData {
  const entityLabels = new Set(props.schema.entityTypes.map((e) => e.label))
  const nodes = props.schema.entityTypes.map((ent) => {
    const color = getEntityColor(ent.label)
    const ungrounded = isUngrounded(ent)
    const hasErr = props.errorKeys?.has(`ENTITY:${ent.label}`)
    const hasWarn = props.warningKeys?.has(`ENTITY:${ent.label}`)
    const badgePrefix = hasErr ? '! ' : ungrounded || hasWarn ? '⚠ ' : ''
    const title = ent.displayName ? `${ent.displayName}\n(${ent.label})` : ent.label

    return {
      id: ent.label,
      data: {
        kind: 'ENTITY',
        label: ent.label,
        displayName: ent.displayName || ent.label,
        primaryKey: ent.primaryKey,
        propCount: ent.properties?.length ?? 0,
        ungrounded,
        hasErr
      },
      style: {
        size: [148, 52] as [number, number],
        fill: hasErr ? '#FEF2F2' : ungrounded ? '#FFFBEB' : '#FFFFFF',
        stroke: hasErr ? '#DC2626' : ungrounded ? '#D97706' : color,
        lineWidth: hasErr || ungrounded ? 2.2 : 1.8,
        lineDash: ungrounded ? [6, 4] : undefined,
        radius: 10,
        labelText: `${badgePrefix}${truncateLabel(title, 22)}`,
        labelPlacement: 'center' as const,
        labelFill: '#0F172A',
        labelFontSize: 12,
        labelFontWeight: 600,
        badgeText: `${ent.properties?.length ?? 0}属性`,
        badgePlacement: 'top-right' as const,
        badgeBackgroundFill: hasErr ? '#DC2626' : ungrounded ? '#D97706' : color,
        badgeFill: '#FFFFFF',
        badgeFontSize: 10
      }
    }
  })

  const edges = props.schema.relationTypes
    .filter((rel) => entityLabels.has(rel.sourceLabel) && entityLabels.has(rel.targetLabel))
    .map((rel, idx) => {
      const id = relationKey(rel, idx)
      const ungrounded = isUngrounded(rel)
      const hasErr = props.errorKeys?.has(`RELATION:${rel.type}`)
      return {
        id,
        source: rel.sourceLabel,
        target: rel.targetLabel,
        data: {
          kind: 'RELATION',
          relType: rel.type,
          relIndex: idx,
          ungrounded
        },
        style: {
          stroke: hasErr ? '#DC2626' : ungrounded ? '#D97706' : '#64748B',
          lineWidth: 1.8,
          lineDash: ungrounded ? [5, 4] : undefined,
          endArrow: true,
          endArrowSize: 7,
          labelText: rel.displayName ? `${rel.displayName} (${rel.type})` : rel.type,
          labelFontSize: 11,
          labelFill: hasErr ? '#DC2626' : ungrounded ? '#B45309' : '#334155',
          labelBackground: true,
          labelBackgroundFill: '#FFFFFF',
          labelBackgroundOpacity: 0.9,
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
    // Ignore transient state errors during re-render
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
      // Ignore viewport animation error
    }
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
    padding: 40,
    data: buildGraphData(),
    layout: createSchemaLayout(layoutMode.value),
    behaviors: ['drag-canvas', 'zoom-canvas', 'drag-element'],
    node: {
      type: 'rect',
      state: {
        selected: {
          lineWidth: 3,
          stroke: '#2563EB',
          shadowColor: 'rgba(37, 99, 235, 0.35)',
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
          lineWidth: 3,
          shadowColor: 'rgba(37, 99, 235, 0.35)',
          shadowBlur: 8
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
    <!-- Floating Layout & Zoom Controls -->
    <div class="canvas-toolbar">
      <el-button-group size="small">
        <el-button
          :type="layoutMode === 'force' ? 'primary' : 'default'"
          @click="switchLayout('force')"
        >
          力导向
        </el-button>
        <el-button
          :type="layoutMode === 'dagre' ? 'primary' : 'default'"
          @click="switchLayout('dagre')"
        >
          层级 Dagre
        </el-button>
        <el-button
          :type="layoutMode === 'circular' ? 'primary' : 'default'"
          @click="switchLayout('circular')"
        >
          环形
        </el-button>
      </el-button-group>

      <div class="zoom-group">
        <el-button size="small" :icon="ZoomIn" title="放大" @click="zoom(1.18)" />
        <el-button size="small" :icon="ZoomOut" title="缩小" @click="zoom(0.85)" />
        <el-button size="small" :icon="FullScreen" title="适应画布" @click="fit" />
      </div>
    </div>

    <!-- Legend -->
    <div class="canvas-legend">
      <span class="leg-item"><i class="sw solid" /> 有原文依据</span>
      <span class="leg-item"><i class="sw dashed" /> 无原文依据（待确认）</span>
      <span class="leg-item"><i class="sw err" /> 校验报错</span>
      <span class="leg-tip">提示：画布仅做拓扑浏览与定位高亮，结构增删改请在右侧表单完成</span>
    </div>

    <div ref="containerRef" class="g6-host" />

    <div v-if="schema.entityTypes.length === 0" class="canvas-empty">
      暂无实体类型定义，可点击左侧「+ 新增实体」或等待 SchemaDiscoveryAgent 生成草稿
    </div>
  </div>
</template>

<style scoped>
.schema-canvas-wrap {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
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
  align-items: center;
  justify-content: space-between;
  pointer-events: none;
}

.canvas-toolbar > * {
  pointer-events: auto;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(6px);
  padding: 3px;
  border-radius: 8px;
  box-shadow: var(--kg-shadow-sm);
}

.zoom-group {
  display: flex;
  gap: 4px;
}

.canvas-legend {
  position: absolute;
  bottom: 12px;
  left: 12px;
  right: 12px;
  z-index: 10;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  padding: 6px 12px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.9);
  border: 1px solid var(--kg-border);
  font-size: 11px;
  color: var(--kg-text-secondary);
  pointer-events: none;
}

.leg-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.sw {
  display: inline-block;
  width: 16px;
  height: 10px;
  border-radius: 3px;
}

.sw.solid {
  border: 2px solid #2563eb;
  background: #ffffff;
}

.sw.dashed {
  border: 2px dashed #d97706;
  background: #fffbeb;
}

.sw.err {
  border: 2px solid #dc2626;
  background: #fef2f2;
}

.leg-tip {
  margin-left: auto;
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
  pointer-events: none;
}
</style>
