<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  ArrowDown,
  ArrowRight,
  ChatDotRound,
  Document,
  Promotion,
  Share
} from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import { useGraphStore } from '@/stores/useGraphStore'
import {
  DEMO_QA_PROMPTS,
  getEntityColor,
  getEntityDisplayName,
  getPropertyDisplayName,
  getRelationDisplayName
} from '@/constants/theme'
import { cleanMarkdownText } from '@/utils/format'
import ExploreGraphCanvas from '@/components/graph/ExploreGraphCanvas.vue'
import type { GraphNode, GraphPathItem } from '@/types/kg'

const workbench = useWorkbenchStore()
const graphStore = useGraphStore()

const questionInput = ref('')
const nodeDrawerOpen = ref(false)
const samplePopoverOpen = ref(false)
const chatScrollRef = ref<HTMLElement | null>(null)

// Hover preview vs locked highlight for graph paths
const hoverNodeKeys = ref<string[]>([])
const hoverEdgeKeys = ref<string[]>([])
const lockedPathIndex = ref<string | null>(null)

const effectiveHighlightNodes = computed(() =>
  hoverNodeKeys.value.length > 0 ? hoverNodeKeys.value : graphStore.highlightNodeKeys
)

const effectiveHighlightEdges = computed(() =>
  hoverEdgeKeys.value.length > 0 ? hoverEdgeKeys.value : graphStore.highlightEdgeKeys
)

const highlightBannerText = computed(() => {
  if (hoverNodeKeys.value.length > 0) return '预览当前多跳路径'
  if (lockedPathIndex.value) return '已锁定选中关联路径'
  return '已聚焦本次问答关联路径'
})

const hasAsked = computed(() => graphStore.qaHistory.length > 0)
const selectedNode = computed(() => graphStore.selectedNode)

const connectedEdges = computed(() => {
  if (!selectedNode.value) return []
  const id = selectedNode.value.id
  return graphStore.edges.filter((e) => e.source === id || e.target === id)
})

function nodeTitle(node: GraphNode): string {
  return (
    node.displayName ||
    node.name ||
    node.primaryKey ||
    String(node.properties?.name ?? '') ||
    node.key ||
    node.id
  )
}

function findNodeTitleById(id: string): string {
  const found = graphStore.nodes.find((n) => n.id === id)
  return found ? nodeTitle(found) : id
}

function extractPathKeys(path: GraphPathItem): { nodes: string[]; edges: string[] } {
  const nodes = Array.from(new Set([...(path.nodeIds || []), ...(path.nodeKeys || [])].filter(Boolean)))
  const edges = Array.from(new Set([...(path.edgeIds || []), ...(path.edgeKeys || [])].filter(Boolean)))
  return { nodes, edges }
}

function formatReadablePath(rawPathText: string): string {
  if (!rawPathText) return ''
  // Replace bracketed English relation codes like -[DEPLOYED_IN]-> with Chinese display names
  return rawPathText.replace(/\[([A-Z0-9_]+)\]/g, (_m, relCode: string) => {
    return `[${getRelationDisplayName(relCode, workbench.activeSchema)}]`
  })
}

async function refreshOverview() {
  if (!workbench.activeProjectId) return
  try {
    await graphStore.loadOverview(workbench.activeProjectId, 200)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载图谱概览失败')
  }
}

function handleSelectNode(node: GraphNode) {
  graphStore.selectedNode = node
  nodeDrawerOpen.value = true
}

async function handleExpandNode(node: GraphNode, hops = 1) {
  if (!workbench.activeProjectId) return
  try {
    const res = await graphStore.expandNode(workbench.activeProjectId, node.id, hops)
    if (res.addedNodes.length === 0 && res.addedEdges.length === 0) {
      ElMessage.info(`「${nodeTitle(node)}」的 ${hops} 跳关联对象已全部展开`)
    } else {
      ElMessage.success(
        `已展开「${nodeTitle(node)}」的 ${hops} 跳关联：新增 ${res.addedNodes.length} 个对象、${res.addedEdges.length} 条关系`
      )
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '展开关联邻居失败')
  }
}

async function submitQuestion(q?: string) {
  if (!workbench.activeProjectId) {
    ElMessage.warning('请先选择一个项目')
    return
  }
  const text = (q ?? questionInput.value).trim()
  if (!text) return
  if (!q) questionInput.value = ''
  samplePopoverOpen.value = false
  lockedPathIndex.value = null
  hoverNodeKeys.value = []
  hoverEdgeKeys.value = []

  try {
    const res = await graphStore.askQuestion(workbench.activeProjectId, text)
    // Automatically highlight all hit entities & multi-hop paths on canvas
    if (res) {
      const nodeSet = new Set<string>(res.highlightedNodeKeys || [])
      const edgeSet = new Set<string>(res.highlightedEdgeKeys || [])
      for (const p of res.graphPaths || []) {
        const keys = extractPathKeys(p)
        keys.nodes.forEach((k) => nodeSet.add(k))
        keys.edges.forEach((k) => edgeSet.add(k))
      }
      graphStore.applyHighlights(Array.from(nodeSet), Array.from(edgeSet))
    }
    await nextTick()
    if (chatScrollRef.value) {
      const turns = chatScrollRef.value.querySelectorAll('.qa-turn')
      const lastTurn = turns[turns.length - 1] as HTMLElement | undefined
      if (lastTurn) {
        lastTurn.scrollIntoView({ behavior: 'smooth', block: 'start' })
      } else {
        chatScrollRef.value.scrollTop = chatScrollRef.value.scrollHeight
      }
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '问答请求失败')
  }
}

function handlePathHoverEnter(path: GraphPathItem) {
  const { nodes, edges } = extractPathKeys(path)
  if (nodes.length > 0 || edges.length > 0) {
    hoverNodeKeys.value = nodes
    hoverEdgeKeys.value = edges
  }
}

function handlePathHoverLeave() {
  hoverNodeKeys.value = []
  hoverEdgeKeys.value = []
}

function lockPathOnCanvas(path: GraphPathItem, key: string) {
  const { nodes, edges } = extractPathKeys(path)
  if (nodes.length === 0 && edges.length === 0) return
  hoverNodeKeys.value = []
  hoverEdgeKeys.value = []
  lockedPathIndex.value = key
  graphStore.applyHighlights(nodes, edges)
}

function handleResetHighlight() {
  hoverNodeKeys.value = []
  hoverEdgeKeys.value = []
  lockedPathIndex.value = null
  graphStore.clearHighlights()
}

watch(
  () => workbench.activeProjectId,
  (pid) => {
    graphStore.reset()
    lockedPathIndex.value = null
    hoverNodeKeys.value = []
    hoverEdgeKeys.value = []
    if (pid) {
      void refreshOverview()
    }
  },
  { immediate: true }
)
</script>

<template>
  <div class="step4-page">
    <!-- Left 66%: Spacious Interactive Explore Canvas -->
    <section class="canvas-panel">
      <ExploreGraphCanvas
        v-model:active-labels="graphStore.activeLabels"
        :nodes="graphStore.nodes"
        :edges="graphStore.edges"
        :schema="workbench.activeSchema"
        :stats="graphStore.stats"
        :highlight-node-keys="effectiveHighlightNodes"
        :highlight-edge-keys="effectiveHighlightEdges"
        :highlight-label="highlightBannerText"
        :expanding-node-id="graphStore.expandingNodeId"
        @select-node="handleSelectNode"
        @expand-node="(n) => handleExpandNode(n, 1)"
        @reset-highlight="handleResetHighlight"
        @refresh="refreshOverview"
      />
    </section>

    <!-- Right 34%: Clean GraphRAG QA Panel -->
    <section class="qa-panel kg-card">
      <div class="qa-header">
        <div class="qa-head-left">
          <el-icon class="qa-head-icon"><ChatDotRound /></el-icon>
          <div>
            <div class="qa-title">图谱问答与溯源</div>
            <div class="qa-sub">结合多跳图谱关系与原文分段实时作答</div>
          </div>
        </div>
      </div>

      <!-- Empty State: 3 Minimalist Scene-Tagged Prompt Cards -->
      <div v-if="!hasAsked" class="qa-empty-stage">
        <div class="empty-intro">
          <div class="intro-title">试试向知识图谱提问</div>
          <div class="intro-desc">
            每次回答会自动在左侧画布高亮关联路径，并附带可核对的文档原文摘录
          </div>
        </div>

        <div class="prompt-cards">
          <button
            v-for="item in DEMO_QA_PROMPTS"
            :key="item.tag"
            type="button"
            class="prompt-card"
            :disabled="graphStore.askingQa"
            @click="submitQuestion(item.question)"
          >
            <div class="pc-top">
              <span class="pc-tag">{{ item.tag }}</span>
              <el-icon class="pc-arrow"><ArrowRight /></el-icon>
            </div>
            <div class="pc-q">{{ item.question }}</div>
          </button>
        </div>
      </div>

      <!-- Active Conversation Stream (90% Reading Area!) -->
      <div v-else ref="chatScrollRef" class="qa-stream">
        <div v-for="msg in graphStore.qaHistory" :key="msg.id" class="qa-turn">
          <div class="user-bubble">{{ msg.question }}</div>

          <div v-if="msg.loading" class="ai-bubble loading">
            正在检索图谱多跳路径与原文依据...
          </div>

          <div v-else-if="msg.error" class="ai-bubble error">
            {{ msg.error }}
          </div>

          <div v-else-if="msg.response" class="ai-bubble">
            <!-- Answer Text (Markdown Cleaned) -->
            <div class="answer-text">{{ cleanMarkdownText(msg.response.answer) }}</div>

            <!-- Interactive Multi-Hop Graph Paths (Hover Preview + Click Lock) -->
            <div v-if="msg.response.graphPaths?.length" class="evidence-block">
              <div class="eb-title">
                <el-icon><Share /></el-icon>
                <span>关联图谱路径（悬停预览，点击锁定）</span>
              </div>
              <div class="path-list">
                <button
                  v-for="(path, idx) in msg.response.graphPaths"
                  :key="idx"
                  type="button"
                  class="path-card"
                  :class="{ locked: lockedPathIndex === `${msg.id}-${idx}` }"
                  @mouseenter="handlePathHoverEnter(path)"
                  @mouseleave="handlePathHoverLeave"
                  @click="lockPathOnCanvas(path, `${msg.id}-${idx}`)"
                >
                  <span class="path-text">{{ formatReadablePath(path.pathText) }}</span>
                </button>
              </div>
            </div>

            <!-- Source Document Excerpts (Cleaned Markdown) -->
            <div v-if="msg.response.vectorHits?.length" class="evidence-block">
              <div class="eb-title">
                <el-icon><Document /></el-icon>
                <span>原文摘录依据（{{ msg.response.vectorHits.length }}）</span>
              </div>
              <div
                v-for="(hit, idx) in msg.response.vectorHits"
                :key="idx"
                class="vector-card"
              >
                <div class="vc-head">
                  <span class="vc-file">{{ hit.filename || `来源文档 ${idx + 1}` }}</span>
                  <span class="vc-anchor">
                    第 {{ hit.pageStart ?? 1 }} 页 · 第 {{ hit.lineStart ?? 1 }}-{{ hit.lineEnd ?? hit.lineStart ?? 1 }} 行
                  </span>
                </div>
                <div class="vc-snippet">
                  {{ cleanMarkdownText(hit.snippet || hit.content || '') }}
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- Footer: Compact Sample Pill (after 1st question) + Input -->
      <div class="qa-footer">
        <div v-if="hasAsked" class="sample-pill-row">
          <el-popover
            v-model:visible="samplePopoverOpen"
            placement="top-start"
            :width="320"
            trigger="click"
          >
            <template #reference>
              <button type="button" class="sample-pill-btn">
                <span>换个示例问题</span>
                <el-icon><ArrowDown /></el-icon>
              </button>
            </template>
            <div class="popover-prompts">
              <button
                v-for="item in DEMO_QA_PROMPTS"
                :key="item.tag"
                type="button"
                class="pop-prompt-item"
                @click="submitQuestion(item.question)"
              >
                <span class="pop-tag">{{ item.tag }}</span>
                <span class="pop-q">{{ item.question }}</span>
              </button>
            </div>
          </el-popover>
        </div>

        <div class="qa-input-bar">
          <el-input
            v-model="questionInput"
            placeholder="输入想查询的拓扑关系或业务问题..."
            :disabled="graphStore.askingQa"
            @keyup.enter="submitQuestion()"
          />
          <el-button
            type="primary"
            :icon="Promotion"
            :loading="graphStore.askingQa"
            @click="submitQuestion()"
          >
            提问
          </el-button>
        </div>
      </div>
    </section>

    <!-- Clean Chinese Node Detail Drawer -->
    <el-drawer
      v-model="nodeDrawerOpen"
      size="400px"
      :title="selectedNode ? nodeTitle(selectedNode) : '对象详情'"
    >
      <div v-if="selectedNode" class="node-detail">
        <div class="nd-head">
          <span
            class="nd-label"
            :style="{ backgroundColor: getEntityColor(selectedNode.label) }"
          >
            {{ getEntityDisplayName(selectedNode.label, workbench.activeSchema) }}
          </span>
          <div class="nd-actions">
            <el-button
              size="small"
              type="primary"
              plain
              :loading="graphStore.expandingNodeId === selectedNode.id"
              @click="handleExpandNode(selectedNode, 1)"
            >
              展开 1 跳
            </el-button>
            <el-button
              size="small"
              plain
              :loading="graphStore.expandingNodeId === selectedNode.id"
              @click="handleExpandNode(selectedNode, 2)"
            >
              展开 2 跳
            </el-button>
          </div>
        </div>

        <div class="nd-section">
          <div class="nd-sec-title">基本属性</div>
          <div class="nd-props">
            <div
              v-for="[k, v] in Object.entries(selectedNode.properties || {}).filter(([key]) => !key.startsWith('_'))"
              :key="k"
              class="nd-prop-row"
            >
              <span class="nd-pk">{{ getPropertyDisplayName(k) }}</span>
              <span class="nd-pv">{{ v }}</span>
            </div>
          </div>
        </div>

        <div class="nd-section">
          <div class="nd-sec-title">当前画布关联关系（{{ connectedEdges.length }}）</div>
          <div class="nd-edges">
            <div v-for="e in connectedEdges" :key="e.id" class="nd-edge-row">
              <span class="edge-dir">{{ e.source === selectedNode.id ? '指向' : '来自' }}</span>
              <span class="edge-rel">{{ getRelationDisplayName(e.type, workbench.activeSchema) }}</span>
              <span class="edge-target">
                {{ findNodeTitleById(e.source === selectedNode.id ? e.target : e.source) }}
              </span>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.step4-page {
  height: 100%;
  padding: 12px 20px 16px;
  display: grid;
  grid-template-columns: 66% 1fr;
  gap: 14px;
  overflow: hidden;
}

.canvas-panel {
  height: 100%;
  min-width: 0;
}

.qa-panel {
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.qa-header {
  padding: 12px 16px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.qa-head-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.qa-head-icon {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: var(--kg-primary-soft);
  color: var(--kg-primary);
  font-size: 16px;
}

.qa-title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.qa-sub {
  font-size: 12px;
  color: var(--kg-text-muted);
  margin-top: 1px;
}

/* Empty State Recommended Prompt Cards */
.qa-empty-stage {
  flex: 1;
  overflow-y: auto;
  padding: 24px 16px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 18px;
}

.empty-intro {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.intro-title {
  font-size: 16px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.intro-desc {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
  line-height: 1.6;
}

.prompt-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.prompt-card {
  text-align: left;
  padding: 13px 14px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 6px;
  transition: all 0.18s ease;
  font-family: inherit;
}

.prompt-card:hover:not(:disabled) {
  transform: translateY(-2px);
  border-color: var(--kg-primary);
  box-shadow: 0 6px 16px rgba(37, 99, 235, 0.08);
}

.pc-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.pc-tag {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: var(--kg-primary);
}

.pc-arrow {
  color: var(--kg-text-muted);
  transition: transform 0.15s ease, color 0.15s ease;
}

.prompt-card:hover .pc-arrow {
  color: var(--kg-primary);
  transform: translateX(2px);
}

.pc-q {
  font-size: 13px;
  color: var(--kg-text-primary);
  line-height: 1.5;
}

/* Conversation Stream */
.qa-stream {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.qa-turn {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.user-bubble {
  align-self: flex-end;
  max-width: 88%;
  padding: 9px 13px;
  border-radius: 12px 12px 2px 12px;
  background: var(--kg-primary);
  color: #ffffff;
  font-size: 13px;
  line-height: 1.55;
}

.ai-bubble {
  align-self: flex-start;
  width: 100%;
  padding: 14px;
  border-radius: 12px 12px 12px 2px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.ai-bubble.loading {
  color: var(--kg-primary);
  font-size: 13px;
}

.ai-bubble.error {
  background: #fef2f2;
  border-color: #fecaca;
  color: #b91c1c;
  font-size: 13px;
}

.answer-text {
  font-size: 13.5px;
  line-height: 1.7;
  color: var(--kg-text-primary);
  white-space: pre-wrap;
}

.evidence-block {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding-top: 10px;
  border-top: 1px solid var(--kg-border);
}

.eb-title {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.path-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.path-card {
  width: 100%;
  text-align: left;
  padding: 8px 10px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid #dbeafe;
  cursor: pointer;
  transition: all 0.15s ease;
  font-family: inherit;
}

.path-card:hover,
.path-card.locked {
  background: #eff6ff;
  border-color: var(--kg-primary);
}

.path-text {
  font-size: 12px;
  color: #1e3a8a;
  line-height: 1.5;
  word-break: break-word;
}

.vector-card {
  padding: 9px 11px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.vc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.vc-file {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.vc-anchor {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.vc-snippet {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
  line-height: 1.6;
  white-space: pre-wrap;
}

/* Footer with Collapsible Sample Pill + Input */
.qa-footer {
  padding: 10px 14px 12px;
  border-top: 1px solid var(--kg-border);
  background: #ffffff;
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}

.sample-pill-row {
  display: flex;
  align-items: center;
}

.sample-pill-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--kg-border);
  background: #f8fafc;
  color: var(--kg-text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.14s ease;
  font-family: inherit;
}

.sample-pill-btn:hover {
  border-color: var(--kg-primary);
  color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.popover-prompts {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.pop-prompt-item {
  text-align: left;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: #f8fafc;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-family: inherit;
}

.pop-prompt-item:hover {
  border-color: #bfdbfe;
  background: #eff6ff;
}

.pop-tag {
  font-size: 11px;
  font-weight: 600;
  color: var(--kg-primary);
}

.pop-q {
  font-size: 12.5px;
  color: var(--kg-text-primary);
  line-height: 1.45;
}

.qa-input-bar {
  display: flex;
  gap: 8px;
}

/* Node Detail Drawer */
.node-detail {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.nd-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.nd-label {
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
}

.nd-actions {
  display: flex;
  gap: 6px;
}

.nd-section {
  border-top: 1px solid var(--kg-border);
  padding-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.nd-sec-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.nd-props {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.nd-prop-row {
  display: grid;
  grid-template-columns: 100px 1fr;
  gap: 8px;
  padding: 7px 10px;
  background: #f8fafc;
  border-radius: 7px;
  font-size: 12.5px;
}

.nd-pk {
  color: var(--kg-text-muted);
}

.nd-pv {
  color: var(--kg-text-primary);
  font-weight: 500;
  word-break: break-word;
}

.nd-edges {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.nd-edge-row {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  padding: 7px 10px;
  background: #f8fafc;
  border-radius: 7px;
  color: var(--kg-text-primary);
}

.edge-dir {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.edge-rel {
  font-weight: 600;
  color: var(--kg-primary);
}

.edge-target {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
