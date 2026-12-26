<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import type { LlmConfigUpdateReq } from '@/types/kg'

const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [val: boolean]
}>()

const store = useWorkbenchStore()
const saving = ref(false)

const form = reactive<LlmConfigUpdateReq>({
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
    label: 'DeepSeek 分组（本地中转 / 官方推荐）',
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

watch(
  () => props.modelValue,
  async (open) => {
    if (!open) return
    await store.refreshLlmConfig()
    if (store.llmConfig) {
      form.mode = store.llmConfig.mode || 'auto'
      form.provider = store.llmConfig.provider || 'openai'
      form.baseUrl = store.llmConfig.baseUrl || ''
      form.model = store.llmConfig.model || ''
      form.embeddingModel = store.llmConfig.embeddingModel || ''
      form.apiKey = ''
    }
  }
)

function applyPreset(providerKey: string) {
  const preset = providerPresets[providerKey]
  if (!preset) return
  form.provider = providerKey
  form.baseUrl = preset.baseUrl
  form.model = preset.model
  form.embeddingModel = preset.embeddingModel
}

async function handleSave() {
  saving.value = true
  try {
    const payload: LlmConfigUpdateReq = {
      mode: form.mode,
      provider: form.provider.trim(),
      baseUrl: form.baseUrl.trim(),
      model: form.model.trim(),
      embeddingModel: form.embeddingModel.trim()
    }
    if (form.apiKey && form.apiKey.trim()) {
      payload.apiKey = form.apiKey.trim()
    }
    const res = await store.updateLlmConfig(payload)
    ElMessage.success(
      `模型运行态已热更新！当前生效模式：${res.effectiveMode === 'real' ? '真实大模型' : '离线演示 Mock'}`
    )
    emit('update:modelValue', false)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新模型配置失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="🧠 运行态大模型配置（热更新，不落盘）"
    width="600px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="current-state-box">
      <div class="state-row">
        <span>当前生效模式：</span>
        <el-tag
          size="small"
          :type="store.llmConfig?.effectiveMode === 'real' ? 'success' : 'warning'"
          effect="dark"
        >
          {{ store.llmConfig?.effectiveMode === 'real' ? '⚡ 真实大模型 (REAL)' : '🧪 离线演示兜底 (MOCK)' }}
        </el-tag>
      </div>
      <div class="state-hint">
        支持面试现场临时填入 API Key 热切真实大模型，配置仅保存在后端内存运行态，重启后恢复环境变量默认值。
      </div>
    </div>

    <el-form label-width="112px" class="llm-form">
      <el-form-item label="运行模式">
        <el-radio-group v-model="form.mode" class="mode-radio-group">
          <el-radio-button value="auto">自动（有 Key 切真模型）</el-radio-button>
          <el-radio-button value="real">强制真实模型</el-radio-button>
          <el-radio-button value="mock">离线 Mock 兜底</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="服务商模板">
        <el-select v-model="form.provider" style="width: 100%" @change="applyPreset">
          <el-option
            v-for="(preset, key) in providerPresets"
            :key="key"
            :label="preset.label"
            :value="key"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="API Base URL">
        <el-input v-model="form.baseUrl" placeholder="https://dashscope.aliyuncs.com/compatible-mode/v1" />
      </el-form-item>

      <el-form-item label="对话推理模型">
        <el-input v-model="form.model" placeholder="qwen-plus / deepseek-chat" />
      </el-form-item>

      <el-form-item label="向量化模型">
        <el-input v-model="form.embeddingModel" placeholder="text-embedding-v3 / text-embedding-3-small" />
      </el-form-item>

      <el-form-item label="API Key">
        <el-input
          v-model="form.apiKey"
          type="password"
          show-password
          :placeholder="
            store.llmConfig?.apiKeyConfigured
              ? `已配置 (${store.llmConfig.apiKeyMasked})，留空则保持不变`
              : '填入新 API Key 以立即激活真实模型'
          "
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" @click="handleSave">
        保存并热生效
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.current-state-box {
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 12px;
  margin-bottom: 16px;
}

.state-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.state-hint {
  margin-top: 6px;
  font-size: 12px;
  color: var(--kg-text-secondary);
  line-height: 1.5;
}

.llm-form {
  margin-top: 8px;
}

.mode-radio-group {
  display: inline-flex;
  flex-wrap: nowrap;
  white-space: nowrap;
}

.mode-radio-group :deep(.el-radio-button__inner) {
  padding: 8px 13px;
  white-space: nowrap;
}
</style>
