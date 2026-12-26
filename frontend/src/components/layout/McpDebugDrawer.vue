<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { VideoPlay, Refresh } from '@element-plus/icons-vue'
import { systemApi } from '@/api/system'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import type { McpCallResult, McpToolDef } from '@/types/kg'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [val: boolean]
}>()

const store = useWorkbenchStore()
const loadingTools = ref(false)
const tools = ref<McpToolDef[]>([])
const selectedTool = ref<McpToolDef | null>(null)
const argsText = ref('{}')
const calling = ref(false)
const lastDurationMs = ref<number | null>(null)
const callResult = ref<McpCallResult | null>(null)
const callError = ref('')

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      void fetchTools()
    }
  }
)

async function fetchTools() {
  loadingTools.value = true
  try {
    const list = await systemApi.listMcpTools()
    tools.value = list ?? []
    if (!selectedTool.value && tools.value.length > 0) {
      selectTool(tools.value[0])
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载 MCP 工具清单失败')
  } finally {
    loadingTools.value = false
  }
}

function buildSampleArgs(tool: McpToolDef): Record<string, unknown> {
  const pid = store.activeProjectId ?? 1
  switch (tool.name) {
    case 'kg_list_projects':
      return {}
    case 'kg_get_schema':
      return { projectId: pid }
    case 'kg_search_subgraph':
      return { projectId: pid, keyword: 'PCS-A1', maxHops: 2 }
    case 'kg_graph_overview':
      return { projectId: pid, limit: 50 }
    case 'kg_graph_expand':
      return { projectId: pid, nodeId: '', hops: 1 }
    case 'kg_vector_search':
      return { projectId: pid, query: 'PCS-A1 直流侧过压脱网 应急预案', topK: 4 }
    case 'kg_hybrid_qa':
      return {
        projectId: pid,
        question: 'PCS-A1 发生直流侧过压脱网会影响哪些站点、启动什么预案、由谁主导处置？',
        topK: 5,
        maxHops: 3
      }
    default: {
      const schema = (tool.inputSchema || tool.parameters) as
        | { properties?: Record<string, { type?: string }> }
        | undefined
      const sample: Record<string, unknown> = {}
      if (schema?.properties) {
        for (const [k, def] of Object.entries(schema.properties)) {
          if (k === 'projectId') sample[k] = pid
          else if (def.type === 'integer' || def.type === 'number') sample[k] = 5
          else if (def.type === 'boolean') sample[k] = true
          else sample[k] = ''
        }
      }
      return sample
    }
  }
}

function selectTool(tool: McpToolDef) {
  selectedTool.value = tool
  argsText.value = JSON.stringify(buildSampleArgs(tool), null, 2)
  callResult.value = null
  callError.value = ''
  lastDurationMs.value = null
}

async function runToolCall() {
  if (!selectedTool.value) return
  let parsed: Record<string, unknown>
  try {
    parsed = argsText.value.trim() ? JSON.parse(argsText.value) : {}
  } catch {
    ElMessage.warning('参数 JSON 格式有误，请检查括号与引号后重试')
    return
  }

  calling.value = true
  callError.value = ''
  const start = performance.now()
  try {
    callResult.value = await systemApi.callMcpTool(selectedTool.value.name, parsed)
    lastDurationMs.value = Math.round(performance.now() - start)
  } catch (err) {
    lastDurationMs.value = Math.round(performance.now() - start)
    callError.value = err instanceof Error ? err.message : 'MCP 调用失败'
  } finally {
    calling.value = false
  }
}

function formatJson(val: unknown): string {
  if (typeof val === 'string') {
    try {
      return JSON.stringify(JSON.parse(val), null, 2)
    } catch {
      return val
    }
  }
  return JSON.stringify(val, null, 2)
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    title="🔌 MCP 工具协议调试台"
    size="620px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="mcp-layout">
      <div class="mcp-toolbar">
        <div class="mcp-desc">
          所有图谱概览、邻居扩展、pgvector 检索与 Hybrid GraphRAG 能力均已按标准 MCP 协议暴露，可供外部 Agent 直接调用。
        </div>
        <el-button size="small" :icon="Refresh" :loading="loadingTools" @click="fetchTools">
          刷新清单
        </el-button>
      </div>

      <div class="tool-list">
        <div
          v-for="tool in tools"
          :key="tool.name"
          class="tool-card"
          :class="{ active: selectedTool?.name === tool.name }"
          @click="selectTool(tool)"
        >
          <div class="tool-name kg-mono">{{ tool.name }}</div>
          <div class="tool-desc">{{ tool.description }}</div>
        </div>
        <el-empty v-if="!loadingTools && tools.length === 0" description="暂无可用 MCP 工具（请确认后端 8090 已启动）" :image-size="60" />
      </div>

      <div v-if="selectedTool" class="call-box">
        <div class="call-head">
          <div>
            <span class="call-title kg-mono">{{ selectedTool.name }}</span>
            <el-tag size="small" type="primary" effect="plain" style="margin-left: 8px">
              POST /api/mcp/call
            </el-tag>
          </div>
          <el-button
            type="primary"
            size="small"
            :icon="VideoPlay"
            :loading="calling"
            @click="runToolCall"
          >
            执行实测调用
          </el-button>
        </div>

        <div class="section-label">调用参数（JSON）</div>
        <el-input
          v-model="argsText"
          type="textarea"
          :rows="6"
          class="kg-mono"
          placeholder="{}"
        />

        <div v-if="callError" class="result-error">
          {{ callError }}
        </div>

        <div v-if="callResult" class="result-box">
          <div class="result-head">
            <span class="section-label" style="margin: 0">返回结果 JSON</span>
            <div class="result-meta">
              <el-tag size="small" :type="callResult.isError ? 'danger' : 'success'" effect="light">
                {{ callResult.isError ? '返回错误' : '调用成功' }}
              </el-tag>
              <span v-if="lastDurationMs !== null" class="kg-mono duration">
                {{ lastDurationMs }} ms
              </span>
            </div>
          </div>
          <pre class="json-pre kg-mono">{{ formatJson(callResult) }}</pre>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<style scoped>
.mcp-layout {
  display: flex;
  flex-direction: column;
  gap: 14px;
  height: 100%;
}

.mcp-toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 10px 12px;
}

.mcp-desc {
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.tool-list {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px;
}

.tool-card {
  padding: 10px 12px;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  background: #ffffff;
  cursor: pointer;
  transition: all 0.15s ease;
}

.tool-card:hover {
  border-color: var(--kg-primary);
}

.tool-card.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
  box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.12);
}

.tool-name {
  font-size: 12px;
  font-weight: 700;
  color: var(--kg-primary);
}

.tool-desc {
  font-size: 12px;
  color: var(--kg-text-secondary);
  margin-top: 4px;
  line-height: 1.4;
}

.call-box {
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-top: 1px solid var(--kg-border);
  padding-top: 12px;
}

.call-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.call-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.section-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.result-error {
  padding: 10px 12px;
  border-radius: 8px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #991b1b;
  font-size: 12px;
}

.result-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.result-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.duration {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.json-pre {
  margin: 0;
  padding: 12px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.5;
  max-height: 300px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
