<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Link, VideoPlay } from '@element-plus/icons-vue'
import { systemApi } from '@/api/system'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import type { LlmConfigUpdateReq, McpCallResult, McpToolDef } from '@/types/kg'

const props = defineProps<{
  modelValue: boolean
  initialTab?: 'metrics' | 'llm' | 'mcp'
}>()

const emit = defineEmits<{
  'update:modelValue': [val: boolean]
}>()

const store = useWorkbenchStore()
const activeTab = ref<'metrics' | 'llm' | 'mcp'>('metrics')

/* ---- Tab 1: Metrics ---- */
const neo4jOk = computed(() => store.metrics?.neo4j?.connected ?? false)
const pgOk = computed(() => store.metrics?.pgvector?.connected ?? false)
const browserUrl = computed(() => store.metrics?.neo4j?.browserUrl || 'http://localhost:7474')

/* ---- Tab 2: LLM Config ---- */
const savingLlm = ref(false)
const llmForm = reactive<LlmConfigUpdateReq>({
  mode: 'auto',
  provider: 'openai',
  baseUrl: 'https://api.deepseek.com/v1',
  model: 'deepseek-chat',
  embeddingModel: 'text-embedding-3-small',
  apiKey: ''
})

const providerPresets: Record<
  string,
  { label: string; baseUrl: string; model: string; embeddingModel: string }
> = {
  deepseek: {
    label: 'DeepSeek 分组（本地中转 / 推荐）',
    baseUrl: 'http://127.0.0.1:3425/v1',
    model: 'auto/deepseek-v4.1-flash',
    embeddingModel: 'local-1024d'
  },
  openai: {
    label: 'OpenAI 兼容（SiliconFlow / OpenAI / vLLM）',
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    embeddingModel: 'text-embedding-3-small'
  },
  dashscope: {
    label: '阿里云 DashScope（通义千问）',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    model: 'qwen-plus',
    embeddingModel: 'text-embedding-v3'
  }
}

function syncLlmForm() {
  if (!store.llmConfig) return
  llmForm.mode = store.llmConfig.mode || 'auto'
  llmForm.provider = store.llmConfig.provider || 'openai'
  llmForm.baseUrl = store.llmConfig.baseUrl || ''
  llmForm.model = store.llmConfig.model || ''
  llmForm.embeddingModel = store.llmConfig.embeddingModel || ''
  llmForm.apiKey = ''
}

function applyPreset(providerKey: string) {
  const preset = providerPresets[providerKey]
  if (!preset) return
  llmForm.provider = providerKey
  llmForm.baseUrl = preset.baseUrl
  llmForm.model = preset.model
  llmForm.embeddingModel = preset.embeddingModel
}

async function handleSaveLlm() {
  savingLlm.value = true
  try {
    const payload: LlmConfigUpdateReq = {
      mode: llmForm.mode,
      provider: llmForm.provider.trim(),
      baseUrl: llmForm.baseUrl.trim(),
      model: llmForm.model.trim(),
      embeddingModel: llmForm.embeddingModel.trim()
    }
    if (llmForm.apiKey && llmForm.apiKey.trim()) {
      payload.apiKey = llmForm.apiKey.trim()
    }
    const res = await store.updateLlmConfig(payload)
    ElMessage.success(
      `模型配置已生效，当前模式：${res.effectiveMode === 'real' ? '真实大模型' : '离线演示模式'}`
    )
    llmForm.apiKey = ''
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新模型配置失败')
  } finally {
    savingLlm.value = false
  }
}

/* ---- Tab 3: MCP Debug ---- */
const loadingTools = ref(false)
const tools = ref<McpToolDef[]>([])
const selectedTool = ref<McpToolDef | null>(null)
const argsText = ref('{}')
const callingMcp = ref(false)
const lastDurationMs = ref<number | null>(null)
const callResult = ref<McpCallResult | null>(null)
const callError = ref('')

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
    ElMessage.warning('参数 JSON 格式有误，请检查括号与引号')
    return
  }

  callingMcp.value = true
  callError.value = ''
  const start = performance.now()
  try {
    callResult.value = await systemApi.callMcpTool(selectedTool.value.name, parsed)
    lastDurationMs.value = Math.round(performance.now() - start)
  } catch (err) {
    lastDurationMs.value = Math.round(performance.now() - start)
    callError.value = err instanceof Error ? err.message : 'MCP 调用失败'
  } finally {
    callingMcp.value = false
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

watch(
  () => props.modelValue,
  async (open) => {
    if (!open) return
    if (props.initialTab) activeTab.value = props.initialTab
    await Promise.allSettled([store.refreshMetrics(), store.refreshLlmConfig()])
    syncLlmForm()
    if (activeTab.value === 'mcp' && tools.value.length === 0) {
      void fetchTools()
    }
  }
)

watch(activeTab, (tab) => {
  if (tab === 'mcp' && tools.value.length === 0) {
    void fetchTools()
  }
})
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    title="系统状态与调试"
    size="560px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-tabs v-model="activeTab" class="sys-tabs">
      <!-- Tab 1: Dual DB Metrics -->
      <el-tab-pane label="双库实证" name="metrics">
        <div class="tab-pane-body">
          <div class="pane-top-row">
            <span class="pane-desc">实时监测图数据库（Neo4j）与向量检索库（PostgreSQL pgvector）状态</span>
            <el-button
              size="small"
              :icon="Refresh"
              :loading="store.systemLoading"
              @click="store.refreshMetrics()"
            >
              刷新
            </el-button>
          </div>

          <div class="db-card">
            <div class="db-head">
              <span class="db-title">Neo4j 图数据库</span>
              <el-tag size="small" :type="neo4jOk ? 'success' : 'danger'" effect="light">
                {{ neo4jOk ? '已连接' : '未连接' }}
              </el-tag>
            </div>
            <div class="stat-grid">
              <div class="stat-item">
                <div class="stat-num kg-mono">{{ store.metrics?.neo4j.nodeCount ?? 0 }}</div>
                <div class="stat-lbl">真实节点数</div>
              </div>
              <div class="stat-item">
                <div class="stat-num kg-mono">{{ store.metrics?.neo4j.edgeCount ?? 0 }}</div>
                <div class="stat-lbl">真实关系数</div>
              </div>
              <div class="stat-item">
                <div class="stat-num kg-mono">{{ store.metrics?.neo4j.constraintCount ?? 0 }}</div>
                <div class="stat-lbl">唯一约束数</div>
              </div>
            </div>
            <a class="ext-link" :href="browserUrl" target="_blank" rel="noopener noreferrer">
              <el-icon><Link /></el-icon>
              <span>打开 Neo4j Browser ({{ browserUrl }})</span>
            </a>
          </div>

          <div class="db-card">
            <div class="db-head">
              <span class="db-title">PostgreSQL + pgvector</span>
              <el-tag size="small" :type="pgOk ? 'success' : 'danger'" effect="light">
                {{ pgOk ? '已连接' : '未连接' }}
              </el-tag>
            </div>
            <div class="stat-grid two-col">
              <div class="stat-item">
                <div class="stat-num kg-mono">{{ store.metrics?.pgvector.documentCount ?? 0 }}</div>
                <div class="stat-lbl">入库文档数</div>
              </div>
              <div class="stat-item">
                <div class="stat-num kg-mono">{{ store.metrics?.pgvector.chunkCount ?? 0 }}</div>
                <div class="stat-lbl">向量分段数</div>
              </div>
            </div>
            <div class="index-row">
              <span class="index-lbl">向量索引</span>
              <span class="index-val kg-mono">
                {{ store.metrics?.pgvector.hnswIndexName || 'idx_kg_doc_chunk_embedding_hnsw' }}
              </span>
            </div>
          </div>

          <div class="db-card">
            <div class="db-head">
              <span class="db-title">当前推理模型</span>
              <el-tag
                size="small"
                :type="store.llmConfig?.effectiveMode === 'real' ? 'success' : 'warning'"
                effect="light"
              >
                {{ store.llmConfig?.effectiveMode === 'real' ? '真实模型' : '离线演示' }}
              </el-tag>
            </div>
            <div class="model-brief">
              <div>
                <span class="mb-lbl">模型标识：</span>
                <span class="kg-mono">{{ store.llmConfig?.model || '未检测' }}</span>
              </div>
              <div>
                <span class="mb-lbl">服务商：</span>
                <span>{{ store.llmConfig?.provider || '-' }}</span>
              </div>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: LLM Runtime Config -->
      <el-tab-pane label="模型配置" name="llm">
        <div class="tab-pane-body">
          <div class="llm-status-box">
            <div class="llm-status-row">
              <span>当前生效模式</span>
              <el-tag
                size="small"
                :type="store.llmConfig?.effectiveMode === 'real' ? 'success' : 'warning'"
                effect="light"
              >
                {{ store.llmConfig?.effectiveMode === 'real' ? '真实大模型运行中' : '离线演示模式' }}
              </el-tag>
            </div>
            <div class="llm-hint">
              支持临时修改 API 地址、模型或 Key 并即时热生效，仅存于当前运行内存，不覆盖本地配置文件。
            </div>
          </div>

          <el-form label-position="top" size="default" class="llm-form">
            <el-form-item label="运行模式">
              <el-radio-group v-model="llmForm.mode" class="mode-group">
                <el-radio-button value="auto">自动切换</el-radio-button>
                <el-radio-button value="real">强制真实模型</el-radio-button>
                <el-radio-button value="mock">离线演示</el-radio-button>
              </el-radio-group>
            </el-form-item>

            <el-form-item label="服务商模板">
              <el-select v-model="llmForm.provider" style="width: 100%" @change="applyPreset">
                <el-option
                  v-for="(preset, key) in providerPresets"
                  :key="key"
                  :label="preset.label"
                  :value="key"
                />
              </el-select>
            </el-form-item>

            <el-form-item label="API Base URL">
              <el-input v-model="llmForm.baseUrl" placeholder="https://api.deepseek.com/v1" />
            </el-form-item>

            <el-form-item label="对话推理模型">
              <el-input v-model="llmForm.model" placeholder="deepseek-chat / qwen-plus" />
            </el-form-item>

            <el-form-item label="向量化模型">
              <el-input v-model="llmForm.embeddingModel" placeholder="local-1024d / text-embedding-v3" />
            </el-form-item>

            <el-form-item label="API Key">
              <el-input
                v-model="llmForm.apiKey"
                type="password"
                show-password
                :placeholder="
                  store.llmConfig?.apiKeyConfigured
                    ? `已配置 (${store.llmConfig.apiKeyMasked})，留空则保持不变`
                    : '填入 API Key 以启用真实模型'
                "
              />
            </el-form-item>

            <div class="form-footer">
              <el-button type="primary" :loading="savingLlm" @click="handleSaveLlm">
                保存并热生效
              </el-button>
            </div>
          </el-form>
        </div>
      </el-tab-pane>

      <!-- Tab 3: MCP Debug -->
      <el-tab-pane label="MCP 调试" name="mcp">
        <div class="tab-pane-body">
          <div class="pane-top-row">
            <span class="pane-desc">图谱查询、子图扩展、向量检索与问答能力均通过标准 MCP 协议暴露</span>
            <el-button size="small" :icon="Refresh" :loading="loadingTools" @click="fetchTools">
              刷新清单
            </el-button>
          </div>

          <div class="tool-grid">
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
          </div>

          <el-empty
            v-if="!loadingTools && tools.length === 0"
            description="暂无可用 MCP 工具，请确认后端服务已启动"
            :image-size="56"
          />

          <div v-if="selectedTool" class="mcp-call-box">
            <div class="call-head">
              <span class="call-name kg-mono">{{ selectedTool.name }}</span>
              <el-button
                type="primary"
                size="small"
                :icon="VideoPlay"
                :loading="callingMcp"
                @click="runToolCall"
              >
                执行调用
              </el-button>
            </div>

            <div class="field-lbl">请求参数（JSON）</div>
            <el-input v-model="argsText" type="textarea" :rows="5" class="kg-mono" />

            <div v-if="callError" class="mcp-err">{{ callError }}</div>

            <div v-if="callResult" class="mcp-result">
              <div class="res-head">
                <span class="field-lbl" style="margin: 0">返回结果</span>
                <div class="res-meta">
                  <el-tag size="small" :type="callResult.isError ? 'danger' : 'success'" effect="light">
                    {{ callResult.isError ? '返回错误' : '调用成功' }}
                  </el-tag>
                  <span v-if="lastDurationMs !== null" class="kg-mono dur">{{ lastDurationMs }} ms</span>
                </div>
              </div>
              <pre class="json-pre kg-mono">{{ formatJson(callResult) }}</pre>
            </div>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>
  </el-drawer>
</template>

<style scoped>
.sys-tabs {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.sys-tabs :deep(.el-tabs__content) {
  flex: 1;
  overflow-y: auto;
  padding-top: 6px;
}

.tab-pane-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.pane-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.pane-desc {
  font-size: 12.5px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.db-card {
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.db-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.db-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}

.stat-grid.two-col {
  grid-template-columns: repeat(2, 1fr);
}

.stat-item {
  background: #ffffff;
  border: 1px solid var(--kg-border);
  border-radius: 8px;
  padding: 10px 8px;
  text-align: center;
}

.stat-num {
  font-size: 18px;
  font-weight: 700;
  color: var(--kg-primary);
}

.stat-lbl {
  font-size: 11.5px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.ext-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--kg-primary);
  text-decoration: none;
  font-weight: 500;
}

.ext-link:hover {
  text-decoration: underline;
}

.index-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
}

.index-lbl {
  color: var(--kg-text-muted);
}

.index-val {
  color: var(--kg-text-primary);
  background: #ffffff;
  border: 1px solid var(--kg-border);
  padding: 2px 8px;
  border-radius: 5px;
  font-size: 11px;
}

.model-brief {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 12.5px;
  color: var(--kg-text-primary);
}

.mb-lbl {
  color: var(--kg-text-muted);
}

.llm-status-box {
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 12px;
}

.llm-status-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.llm-hint {
  margin-top: 6px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.llm-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.mode-group {
  display: inline-flex;
  flex-wrap: nowrap;
}

.form-footer {
  display: flex;
  justify-content: flex-end;
  padding-top: 4px;
}

.tool-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px;
}

.tool-card {
  padding: 10px 12px;
  border-radius: 9px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  cursor: pointer;
  transition: all 0.16s ease;
}

.tool-card:hover {
  border-color: var(--kg-primary);
}

.tool-card.active {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.tool-name {
  font-size: 12px;
  font-weight: 700;
  color: var(--kg-primary);
}

.tool-desc {
  margin-top: 4px;
  font-size: 11.5px;
  color: var(--kg-text-secondary);
  line-height: 1.4;
}

.mcp-call-box {
  border-top: 1px solid var(--kg-border);
  padding-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.call-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.call-name {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.field-lbl {
  font-size: 12px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.mcp-err {
  padding: 9px 11px;
  border-radius: 8px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #991b1b;
  font-size: 12px;
}

.mcp-result {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.res-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.res-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.dur {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.json-pre {
  margin: 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 11.5px;
  line-height: 1.5;
  max-height: 280px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
