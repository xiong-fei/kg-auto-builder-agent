<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ArrowRight, Refresh, ArrowDown, ArrowUp } from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import {
  formatTraceEventType,
  formatWorkflowStage,
  resolveAgentBadge
} from '@/constants/theme'
import { formatTime } from '@/utils/format'
import type { AgentTraceItem } from '@/types/kg'

const store = useWorkbenchStore()
const listRef = ref<HTMLElement | null>(null)
const expandedIds = ref<Set<string>>(new Set())

const orderedTraces = computed(() => store.traces)

const streamStatusBadge = computed(() => {
  const run = store.activeRun
  if (!run) {
    return { text: '待启动', cls: 'idle' }
  }
  if (run.status === 'COMPLETED') {
    return { text: '已完成', cls: 'done' }
  }
  if (run.status === 'FAILED') {
    return { text: '执行异常', cls: 'error' }
  }
  if (run.status === 'WAITING_SCHEMA_APPROVAL') {
    return { text: '等待确认结构', cls: 'waiting' }
  }
  if (run.status === 'WAITING_DATA_REVIEW') {
    return { text: '等待人工核对', cls: 'waiting' }
  }
  if (store.sseConnected) {
    return { text: '实时同步中', cls: 'live' }
  }
  return { text: '连接同步中', cls: 'waiting' }
})

const canReconnect = computed(() => {
  const s = store.activeRun?.status
  return Boolean(
    store.activeRunId &&
      s &&
      s !== 'COMPLETED' &&
      s !== 'FAILED'
  )
})

function traceKey(item: AgentTraceItem, index: number): string {
  return item.id !== undefined && item.id !== null ? String(item.id) : `idx-${index}`
}

function hasDetail(item: AgentTraceItem): boolean {
  if (!item.detail) return false
  if (typeof item.detail === 'string') return item.detail.trim().length > 0
  return Object.keys(item.detail).length > 0
}

function formatDetail(detail: AgentTraceItem['detail']): string {
  if (!detail) return ''
  if (typeof detail === 'string') {
    try {
      return JSON.stringify(JSON.parse(detail), null, 2)
    } catch {
      return detail
    }
  }
  return JSON.stringify(detail, null, 2)
}

function extractDuration(item: AgentTraceItem): number | null {
  if (typeof item.durationMs === 'number') return item.durationMs
  if (item.detail && typeof item.detail === 'object') {
    const d = (item.detail as Record<string, unknown>).durationMs
    if (typeof d === 'number') return d
  }
  return null
}

function toggleExpand(key: string) {
  const next = new Set(expandedIds.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  expandedIds.value = next
}

function handleReconnect() {
  if (store.activeRunId && canReconnect.value) {
    store.connectRunStream(store.activeRunId)
  }
}

function jumpToBreakpoint() {
  if (store.activeBreakpoint === 'SCHEMA_APPROVAL') {
    store.setStep(2)
  } else if (store.activeBreakpoint === 'DATA_REVIEW') {
    store.setStep(3)
  }
  store.traceDrawerOpen = false
}

watch(
  () => [store.traceDrawerOpen, store.traces.length],
  async ([open]) => {
    if (!open) return
    await nextTick()
    if (listRef.value) {
      listRef.value.scrollTop = listRef.value.scrollHeight
    }
  }
)
</script>

<template>
  <el-drawer
    v-model="store.traceDrawerOpen"
    size="440px"
    :with-header="false"
    class="trace-overlay-drawer"
  >
    <div class="trace-drawer-inner">
      <div class="drawer-header">
        <div class="header-left">
          <span class="drawer-title">运行记录与过程</span>
          <span class="status-pill" :class="streamStatusBadge.cls">
            <span class="status-dot" />
            {{ streamStatusBadge.text }}
          </span>
        </div>
        <div class="header-actions">
          <el-button
            v-if="canReconnect"
            size="small"
            text
            :icon="Refresh"
            title="刷新运行状态"
            @click="handleReconnect"
          />
          <el-button size="small" text @click="store.traceDrawerOpen = false">
            关闭
          </el-button>
        </div>
      </div>

      <!-- Breakpoint Quick Action -->
      <div v-if="store.activeBreakpoint" class="breakpoint-card">
        <div class="bp-top">
          <span class="kg-pulse-dot" />
          <span class="bp-title">
            {{
              store.activeBreakpoint === 'SCHEMA_APPROVAL'
                ? '等待确认概念结构'
                : '等待人工核对数据'
            }}
          </span>
        </div>
        <div class="bp-desc">
          {{
            store.activeBreakpoint === 'SCHEMA_APPROVAL'
              ? '结构建模助手已完成文档梳理，请确认实体和关系结构后继续抽取。'
              : '数据抽取与冲突检查已完成，请先处理待确认项后再写入图谱。'
          }}
        </div>
        <el-button size="small" type="warning" plain @click="jumpToBreakpoint">
          前往处理
          <el-icon style="margin-left: 4px"><ArrowRight /></el-icon>
        </el-button>
      </div>

      <!-- Timeline Stream -->
      <div ref="listRef" class="trace-list">
        <div
          v-for="(item, idx) in orderedTraces"
          :key="traceKey(item, idx)"
          class="trace-card"
        >
          <div
            class="trace-accent"
            :style="{ backgroundColor: resolveAgentBadge(item.agentName).color }"
          />
          <div class="trace-content">
            <div class="trace-meta">
              <span
                class="agent-badge"
                :style="{
                  color: resolveAgentBadge(item.agentName).color,
                  backgroundColor: resolveAgentBadge(item.agentName).bg
                }"
              >
                {{ resolveAgentBadge(item.agentName).displayName }}
              </span>
              <span class="trace-time kg-mono">{{ formatTime(item.createdAt) }}</span>
            </div>

            <div class="trace-title">{{ item.title }}</div>

            <div class="trace-tags">
              <span v-if="item.stage" class="mini-tag">
                {{ formatWorkflowStage(item.stage) }}
              </span>
              <span v-if="item.eventType" class="mini-tag muted">
                {{ formatTraceEventType(item.eventType) }}
              </span>
              <span v-if="extractDuration(item) !== null" class="mini-tag duration kg-mono">
                {{ extractDuration(item) }}ms
              </span>
            </div>

            <div v-if="hasDetail(item)" class="detail-toggle-row">
              <button
                type="button"
                class="detail-toggle"
                @click="toggleExpand(traceKey(item, idx))"
              >
                <span>{{ expandedIds.has(traceKey(item, idx)) ? '收起原始报文' : '查看原始报文' }}</span>
                <el-icon>
                  <ArrowUp v-if="expandedIds.has(traceKey(item, idx))" />
                  <ArrowDown v-else />
                </el-icon>
              </button>
            </div>

            <pre
              v-if="hasDetail(item) && expandedIds.has(traceKey(item, idx))"
              class="detail-pre kg-mono"
            >{{ formatDetail(item.detail) }}</pre>
          </div>
        </div>

        <div v-if="orderedTraces.length === 0" class="empty-trace">
          <div class="empty-title">暂无运行记录</div>
          <div class="empty-desc">
            在「导入文档」步骤开始分析后，系统会按阶段记录结构梳理、信息抽取与质量核对的完整过程。
          </div>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<style scoped>
.trace-drawer-inner {
  height: 100%;
  display: flex;
  flex-direction: column;
  margin: -20px;
  height: calc(100% + 40px);
}

.drawer-header {
  height: 54px;
  padding: 0 18px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
  background: #ffffff;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.drawer-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  padding: 2px 8px;
  border-radius: 999px;
  font-weight: 500;
}

.status-pill.done {
  background: #ecfdf5;
  color: #047857;
}

.status-pill.live {
  background: #eff6ff;
  color: #1d4ed8;
}

.status-pill.waiting {
  background: #fffbeb;
  color: #b45309;
}

.status-pill.error {
  background: #fef2f2;
  color: #b91c1c;
}

.status-pill.idle {
  background: #f1f5f9;
  color: #64748b;
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}

.breakpoint-card {
  margin: 12px 16px 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}

.bp-top {
  display: flex;
  align-items: center;
  gap: 8px;
}

.bp-title {
  font-size: 13px;
  font-weight: 600;
  color: #92400e;
}

.bp-desc {
  font-size: 12px;
  color: #92400e;
  line-height: 1.5;
}

.trace-list {
  flex: 1;
  overflow-y: auto;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: #f8fafc;
}

.trace-card {
  display: flex;
  flex-shrink: 0;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
}

.trace-accent {
  width: 3px;
  flex-shrink: 0;
}

.trace-content {
  flex: 1;
  min-width: 0;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.trace-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.agent-badge {
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 6px;
}

.trace-time {
  font-size: 11px;
  color: var(--kg-text-muted);
}

.trace-title {
  font-size: 13px;
  color: var(--kg-text-primary);
  line-height: 1.5;
  word-break: break-word;
}

.trace-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.mini-tag {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 5px;
  background: #f1f5f9;
  color: #334155;
}

.mini-tag.muted {
  color: #64748b;
}

.mini-tag.duration {
  background: #eff6ff;
  color: #1d4ed8;
}

.detail-toggle-row {
  display: flex;
  margin-top: 2px;
}

.detail-toggle {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: none;
  background: transparent;
  padding: 0;
  font-size: 11.5px;
  color: var(--kg-text-muted);
  cursor: pointer;
}

.detail-toggle:hover {
  color: var(--kg-primary);
}

.detail-pre {
  margin: 0;
  padding: 10px;
  border-radius: 8px;
  background: #0f172a;
  color: #cbd5e1;
  font-size: 11px;
  line-height: 1.5;
  max-height: 200px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}

.empty-trace {
  margin: auto 0;
  padding: 36px 20px;
  text-align: center;
  color: var(--kg-text-muted);
}

.empty-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.empty-desc {
  margin-top: 8px;
  font-size: 12.5px;
  line-height: 1.6;
}
</style>
