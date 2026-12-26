<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Promotion, Location, Share, Document } from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import { useGraphStore } from '@/stores/useGraphStore'
import { DEMO_QA_PROMPTS, getEntityColor } from '@/constants/theme'
import ExploreGraphCanvas from '@/components/graph/ExploreGraphCanvas.vue'
import type { GraphNode, GraphPathItem } from '@/types/kg'

const workbench = useWorkbenchStore()
const graphStore = useGraphStore()

const questionInput = ref('')
const nodeDrawerOpen = ref(false)
const chatScrollRef = ref<HTMLElement | null>(null)

const selectedNode = computed(() => graphStore.selectedNode)

const connectedEdges = computed(() => {
  if (!selectedNode.value) return []
  const id = selectedNode.value.id
  return graphStore.edges.filter((e) => e.source === id || e.target === id)
})

function nodeTitle(node: GraphNode): string {
  return (
    node.name ||
    node.primaryKey ||
    String(node.properties?.name ?? '') ||
    node.key ||
    node.id
  )
}

async function refreshOverview() {
  if (!workbench.activeProjectId) return
  try {
    await graphStore.loadOverview(workbench.activeProjectId, 200)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载 Neo4j 图谱概览失败')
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
      ElMessage.info(`节点「${nodeTitle(node)}」周边 ${hops} 跳邻居已全部展示`)
    } else {
      ElMessage.success(
        `已扩展「${nodeTitle(node)}」的 ${hops} 跳邻接子图：+${res.addedNodes.length} 节点 / +${res.addedEdges.length} 关系`
      )
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '邻居子图扩展失败')
  }
}

async function submitQuestion(q?: string) {
  if (!workbench.activeProjectId) {
    ElMessage.warning('请先选择一个图谱项目')
    return
  }
  const text = (q ?? questionInput.value).trim()
  if (!text) return
  if (!q) questionInput.value = ''

  try {
    await graphStore.askQuestion(workbench.activeProjectId, text)
    await nextTick()
    if (chatScrollRef.value) {
      chatScrollRef.value.scrollTop = chatScrollRef.value.scrollHeight
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : 'GraphRAG 问答失败')
  }
}

function locatePathOnCanvas(path: GraphPathItem) {
  if (!path.nodeIds?.length && !path.edgeIds?.length) {
    ElMessage.info('该路径未附带图谱节点 ID')
    return
  }
  graphStore.applyHighlights(path.nodeIds ?? [], path.edgeIds ?? [])
  ElMessage.success('已在左侧画布高亮定位该条多跳推理路径')
}

watch(
  () => workbench.activeProjectId,
  (pid) => {
    graphStore.reset()
    if (pid) {
      void refreshOverview()
    }
  },
  { immediate: true }
)
</script>

<template>
  <div class="step4-page">
    <!-- Left 68%: Interactive Neo4j G6 v5 Explore Canvas -->
    <section class="canvas-panel">
      <ExploreGraphCanvas
        v-model:active-labels="graphStore.activeLabels"
        :nodes="graphStore.nodes"
        :edges="graphStore.edges"
        :stats="graphStore.stats"
        :highlight-node-keys="graphStore.highlightNodeKeys"
        :highlight-edge-keys="graphStore.highlightEdgeKeys"
        :expanding-node-id="graphStore.expandingNodeId"
        @select-node="handleSelectNode"
        @expand-node="(n) => handleExpandNode(n, 1)"
        @reset-highlight="graphStore.clearHighlights()"
        @refresh="refreshOverview"
      />
    </section>

    <!-- Right 32%: Hybrid GraphRAG Chat Panel -->
    <section class="qa-panel kg-card">
      <div class="qa-header">
        <div>
          <div class="qa-title">✨ 建完即问 · Hybrid GraphRAG</div>
          <div class="qa-sub">pgvector 语义召回 + Neo4j 多跳推理 + 画布联动高亮</div>
        </div>
        <el-tag size="small" color="#F5F3FF" style="color: #7C3AED; border-color: #DDD6FE">
          GraphQAAgent
        </el-tag>
      </div>

      <!-- Demo Quick Prompts -->
      <div class="demo-prompts">
        <div class="dp-label">⚡ 星海微电网一键演示提问</div>
        <div class="dp-list">
          <button
            v-for="item in DEMO_QA_PROMPTS"
            :key="item.title"
            type="button"
            class="dp-bubble"
            :disabled="graphStore.askingQa"
            @click="submitQuestion(item.question)"
          >
            <div class="dp-title">{{ item.title }}</div>
            <div class="dp-q">{{ item.question }}</div>
          </button>
        </div>
      </div>

      <!-- QA Messages Stream -->
      <div ref="chatScrollRef" class="qa-stream">
        <div v-for="msg in graphStore.qaHistory" :key="msg.id" class="qa-turn">
          <div class="user-bubble">{{ msg.question }}</div>

          <div v-if="msg.loading" class="ai-bubble loading">
            ⏳ GraphQAAgent 正在并行检索 pgvector 切片与 Neo4j 多跳子图路径...
          </div>

          <div v-else-if="msg.error" class="ai-bubble error">
            ⚠️ {{ msg.error }}
          </div>

          <div v-else-if="msg.response" class="ai-bubble">
            <!-- Agent Steps Pills -->
            <div v-if="msg.response.agentSteps?.length" class="agent-steps">
              <span
                v-for="(st, idx) in msg.response.agentSteps"
                :key="idx"
                class="step-chip"
              >
                #{{ st.step ?? idx + 1 }} {{ st.tool || '推理' }}：{{ st.summary }}
              </span>
            </div>

            <!-- Final Answer -->
            <div class="answer-text">{{ msg.response.answer }}</div>

            <!-- Neo4j Multi-Hop Paths -->
            <div v-if="msg.response.graphPaths?.length" class="evidence-block">
              <div class="eb-title">
                <el-icon><Share /></el-icon>
                <span>Neo4j 多跳图谱路径 ({{ msg.response.graphPaths.length }})</span>
              </div>
              <div
                v-for="(path, idx) in msg.response.graphPaths"
                :key="idx"
                class="path-card"
              >
                <div class="path-text kg-mono">{{ path.pathText }}</div>
                <el-button
                  size="small"
                  type="primary"
                  plain
                  :icon="Location"
                  @click="locatePathOnCanvas(path)"
                >
                  📍画布定位
                </el-button>
              </div>
            </div>

            <!-- PGVector Source Chunks -->
            <div v-if="msg.response.vectorHits?.length" class="evidence-block">
              <div class="eb-title">
                <el-icon><Document /></el-icon>
                <span>PGVector 原文切片依据 ({{ msg.response.vectorHits.length }})</span>
              </div>
              <div
                v-for="(hit, idx) in msg.response.vectorHits"
                :key="idx"
                class="vector-card"
              >
                <div class="vc-head">
                  <span class="vc-file">{{ hit.filename || `文档 #${hit.documentId ?? idx + 1}` }}</span>
                  <div class="vc-badges">
                    <span class="vc-anchor kg-mono">
                      #{{ hit.chunkIndex ?? hit.chunkId ?? idx }} · P{{ hit.pageStart ?? 1 }} · L{{ hit.lineStart ?? 1 }}-L{{ hit.lineEnd ?? hit.lineStart ?? 1 }}
                    </span>
                    <span v-if="typeof hit.score === 'number'" class="vc-score kg-mono">
                      {{ (hit.score * 100).toFixed(1) }}%
                    </span>
                  </div>
                </div>
                <div class="vc-snippet">{{ hit.snippet || hit.content }}</div>
              </div>
            </div>
          </div>
        </div>

        <div v-if="graphStore.qaHistory.length === 0" class="qa-empty">
          点击上方任意演示提问气泡，或在下方输入自然语言问题，体验图谱路径高亮与原文溯源！
        </div>
      </div>

      <!-- Input Footer -->
      <div class="qa-input-bar">
        <el-input
          v-model="questionInput"
          placeholder="输入跨文档或拓扑关系问题，回车提问..."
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
    </section>

    <!-- Node Detail Slide-out Drawer -->
    <el-drawer
      v-model="nodeDrawerOpen"
      size="400px"
      :title="selectedNode ? `🔷 节点详情 · ${nodeTitle(selectedNode)}` : '节点详情'"
    >
      <div v-if="selectedNode" class="node-detail">
        <div class="nd-head">
          <span
            class="nd-label"
            :style="{ backgroundColor: getEntityColor(selectedNode.label) }"
          >
            {{ selectedNode.label }}
          </span>
          <span class="nd-id kg-mono">ID: {{ selectedNode.id }}</span>
        </div>

        <div class="nd-actions">
          <el-button
            size="small"
            type="primary"
            plain
            :loading="graphStore.expandingNodeId === selectedNode.id"
            @click="handleExpandNode(selectedNode, 1)"
          >
            展开 1 跳邻居
          </el-button>
          <el-button
            size="small"
            plain
            :loading="graphStore.expandingNodeId === selectedNode.id"
            @click="handleExpandNode(selectedNode, 2)"
          >
            展开 2 跳邻居
          </el-button>
        </div>

        <div class="nd-section">
          <div class="nd-sec-title">节点属性</div>
          <div class="nd-props">
            <div
              v-for="[k, v] in Object.entries(selectedNode.properties || {})"
              :key="k"
              class="nd-prop-row"
            >
              <span class="nd-pk kg-mono">{{ k }}</span>
              <span class="nd-pv">{{ v }}</span>
            </div>
          </div>
        </div>

        <div class="nd-section">
          <div class="nd-sec-title">当前画布相连关系 ({{ connectedEdges.length }})</div>
          <div class="nd-edges">
            <div v-for="e in connectedEdges" :key="e.id" class="nd-edge-row kg-mono">
              {{ e.source === selectedNode.id ? '→' : '←' }} [{{ e.type }}] {{ e.source === selectedNode.id ? e.target : e.source }}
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
  padding: 12px 16px;
  display: grid;
  grid-template-columns: 68% 1fr;
  gap: 12px;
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
  padding: 12px 14px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-shrink: 0;
}

.qa-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.qa-sub {
  font-size: 11.5px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.demo-prompts {
  padding: 10px 12px;
  background: #f8fafc;
  border-bottom: 1px solid var(--kg-border);
  flex-shrink: 0;
}

.dp-label {
  font-size: 11px;
  font-weight: 700;
  color: var(--kg-ai-accent);
  margin-bottom: 6px;
}

.dp-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.dp-bubble {
  text-align: left;
  padding: 7px 10px;
  border-radius: 9px;
  border: 1px solid #ddd6fe;
  background: #ffffff;
  cursor: pointer;
  transition: all 0.14s ease;
}

.dp-bubble:hover:not(:disabled) {
  border-color: var(--kg-ai-accent);
  background: #f5f3ff;
}

.dp-title {
  font-size: 11px;
  font-weight: 700;
  color: var(--kg-ai-accent);
}

.dp-q {
  font-size: 12px;
  color: var(--kg-text-primary);
  margin-top: 2px;
  line-height: 1.4;
}

.qa-stream {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.qa-turn {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.user-bubble {
  align-self: flex-end;
  max-width: 90%;
  padding: 9px 12px;
  border-radius: 12px 12px 2px 12px;
  background: var(--kg-primary);
  color: #ffffff;
  font-size: 13px;
  line-height: 1.5;
}

.ai-bubble {
  align-self: flex-start;
  width: 100%;
  padding: 12px;
  border-radius: 12px 12px 12px 2px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.ai-bubble.loading {
  color: var(--kg-ai-accent);
  font-size: 12.5px;
}

.ai-bubble.error {
  background: #fef2f2;
  border-color: #fecaca;
  color: #b91c1c;
  font-size: 12.5px;
}

.agent-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.step-chip {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: #f5f3ff;
  color: #6d28d9;
  border: 1px solid #ddd6fe;
}

.answer-text {
  font-size: 13px;
  line-height: 1.65;
  color: var(--kg-text-primary);
  white-space: pre-wrap;
}

.evidence-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 8px;
  border-top: 1px solid var(--kg-border);
}

.eb-title {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  font-weight: 700;
  color: var(--kg-text-secondary);
}

.path-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 7px 9px;
  border-radius: 8px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
}

.path-text {
  font-size: 11.5px;
  color: #1e3a8a;
  line-height: 1.45;
  word-break: break-all;
}

.vector-card {
  padding: 8px 10px;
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
  gap: 6px;
  flex-wrap: wrap;
}

.vc-file {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.vc-badges {
  display: flex;
  align-items: center;
  gap: 5px;
}

.vc-anchor {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
}

.vc-score {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #047857;
  font-weight: 700;
}

.vc-snippet {
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.qa-empty {
  margin: auto 0;
  text-align: center;
  font-size: 12px;
  color: var(--kg-text-muted);
  padding: 20px;
  line-height: 1.6;
}

.qa-input-bar {
  padding: 10px 12px;
  border-top: 1px solid var(--kg-border);
  display: flex;
  gap: 8px;
  flex-shrink: 0;
  background: #ffffff;
}

.node-detail {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.nd-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.nd-label {
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  padding: 3px 10px;
  border-radius: 999px;
}

.nd-id {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.nd-actions {
  display: flex;
  gap: 8px;
}

.nd-section {
  border-top: 1px solid var(--kg-border);
  padding-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.nd-sec-title {
  font-size: 12.5px;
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
  grid-template-columns: 110px 1fr;
  gap: 8px;
  padding: 6px 8px;
  background: #f8fafc;
  border-radius: 6px;
  font-size: 12px;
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
  gap: 5px;
}

.nd-edge-row {
  font-size: 11.5px;
  padding: 6px 8px;
  background: #eff6ff;
  color: #1e3a8a;
  border-radius: 6px;
  word-break: break-all;
}
</style>
