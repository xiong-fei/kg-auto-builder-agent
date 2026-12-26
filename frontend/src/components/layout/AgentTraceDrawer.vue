<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ArrowRight, Refresh } from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import { resolveAgentBadge } from '@/constants/theme'
import { formatTime } from '@/utils/format'
import type { AgentTraceItem } from '@/types/kg'

const store = useWorkbenchStore()
const listRef = ref<HTMLElement | null>(null)
const expandedIds = ref<Set<string>>(new Set())

const reversedOrOrderedTraces = computed(() => store.traces)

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
  if (store.activeRunId) {
    store.connectRunStream(store.activeRunId)
  }
}

function jumpToBreakpoint() {
  if (store.activeBreakpoint === 'SCHEMA_APPROVAL') {
    store.setStep(2)
  } else if (store.activeBreakpoint === 'DATA_REVIEW') {
    store.setStep(3)
  }
}

watch(
  () => store.traces.length,
  async () => {
    await nextTick()
    if (listRef.value) {
      listRef.value.scrollTop = listRef.value.scrollHeight
    }
  }
)
</script>

<template>
  <aside class="trace-drawer">
    <div class="drawer-header">
      <div class="header-left">
        <span class="drawer-title">🤖 Agent 实时思维流</span>
        <span
          class="sse-pill"
          :class="{ online: store.sseConnected, idle: !store.activeRunId }"
        >
          <span class="sse-dot" />
          {{
            !store.activeRunId
              ? '待启动'
              : store.sseConnected
                ? 'SSE 实时中'
                : '断线重连中'
          }}
        </span>
      </div>
      <div class="header-actions">
        <el-button
          v-if="store.activeRunId"
          size="small"
          text
          :icon="Refresh"
          title="重新订阅 SSE 轨迹"
          @click="handleReconnect"
        />
      </div>
    </div>

    <!-- Pinned Breakpoint Guidance Card -->
    <div v-if="store.activeBreakpoint" class="breakpoint-pin">
      <div class="bp-top">
        <span class="kg-pulse-dot" />
        <span class="bp-title">
          {{
            store.activeBreakpoint === 'SCHEMA_APPROVAL'
              ? '⏸ 断点 1：等待人工确认 Schema'
              : '⏸ 断点 2：等待人工质量核对'
          }}
        </span>
      </div>
      <div class="bp-body">
        <div v-if="store.activeBreakpoint === 'SCHEMA_APPROVAL'">
          SchemaDiscoveryAgent 已完成本体归纳并挂起。请审阅实体主键与关系拓扑，确认发布后继续批量抽取。
        </div>
        <div v-else>
          ExtractionAgent 与 QualityCriticAgent 已完成抽取与冲突体检。请先清零错误、缺失端点与多口径冲突后幂等入图。
        </div>
      </div>
      <el-button
        size="small"
        type="warning"
        plain
        class="bp-btn"
        @click="jumpToBreakpoint"
      >
        前往核对台处理
        <el-icon style="margin-left: 4px"><ArrowRight /></el-icon>
      </el-button>
    </div>

    <!-- Agent Legend Strip -->
    <div class="agent-legend">
      <span class="legend-chip" style="--c: #2563EB">SchemaDiscovery</span>
      <span class="legend-chip" style="--c: #0D9488">Extraction</span>
      <span class="legend-chip" style="--c: #D97706">QualityCritic</span>
      <span class="legend-chip" style="--c: #7C3AED">GraphQA</span>
    </div>

    <!-- Timeline Stream -->
    <div ref="listRef" class="trace-list">
      <div
        v-for="(item, idx) in reversedOrOrderedTraces"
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
            <span v-if="item.stage" class="mini-tag">{{ item.stage }}</span>
            <span v-if="item.eventType" class="mini-tag muted">{{ item.eventType }}</span>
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
              {{ expandedIds.has(traceKey(item, idx)) ? '收起 detail_json ▲' : '展开 detail_json ▼' }}
            </button>
          </div>

          <pre
            v-if="hasDetail(item) && expandedIds.has(traceKey(item, idx))"
            class="detail-pre kg-mono"
          >{{ formatDetail(item.detail) }}</pre>
        </div>
      </div>

      <div v-if="reversedOrOrderedTraces.length === 0" class="empty-trace">
        <div class="empty-icon">📡</div>
        <div class="empty-title">暂无实时思维轨迹</div>
        <div class="empty-desc">
          在 Step 1 点击「🚀 启动自动建模 Agent」后，此处将通过 SSE 实时直播 4 个子 Agent 的拆批、工具调用与决策过程。
        </div>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.trace-drawer {
  width: 340px;
  flex-shrink: 0;
  height: 100%;
  background: #ffffff;
  border-left: 1px solid var(--kg-border);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.drawer-header {
  height: 46px;
  padding: 0 14px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.drawer-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--kg-text-primary);
}

.sse-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
  background: #fffbeb;
  color: #b45309;
  font-weight: 500;
}

.sse-pill.online {
  background: #ecfdf5;
  color: #047857;
}

.sse-pill.idle {
  background: #f1f5f9;
  color: #64748b;
}

.sse-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}

.breakpoint-pin {
  margin: 10px 12px 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fcd34d;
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
  font-size: 12px;
  font-weight: 700;
  color: #b45309;
}

.bp-body {
  font-size: 12px;
  color: #92400e;
  line-height: 1.5;
}

.bp-btn {
  align-self: flex-start;
}

.agent-legend {
  padding: 8px 12px;
  border-bottom: 1px solid var(--kg-border);
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex-shrink: 0;
  background: #f8fafc;
}

.legend-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 10px;
  color: var(--kg-text-secondary);
  font-weight: 500;
}

.legend-chip::before {
  content: '';
  width: 7px;
  height: 7px;
  border-radius: 2px;
  background: var(--c);
}

.trace-list {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.trace-card {
  display: flex;
  flex-shrink: 0;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
  transition: border-color 0.15s ease;
}

.trace-card:hover {
  border-color: var(--kg-border-strong);
}

.trace-accent {
  width: 3px;
  flex-shrink: 0;
}

.trace-content {
  flex: 1;
  min-width: 0;
  padding: 9px 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.trace-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.agent-badge {
  font-size: 11px;
  font-weight: 700;
  padding: 1px 7px;
  border-radius: 6px;
  max-width: 210px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trace-time {
  font-size: 11px;
  color: var(--kg-text-muted);
  flex-shrink: 0;
}

.trace-title {
  font-size: 12.5px;
  color: var(--kg-text-primary);
  line-height: 1.45;
  word-break: break-word;
}

.trace-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.mini-tag {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 4px;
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
}

.detail-toggle {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 11px;
  color: var(--kg-primary);
  cursor: pointer;
  font-weight: 500;
}

.detail-toggle:hover {
  text-decoration: underline;
}

.detail-pre {
  margin: 0;
  padding: 8px;
  border-radius: 6px;
  background: #0f172a;
  color: #cbd5e1;
  font-size: 11px;
  line-height: 1.45;
  max-height: 180px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}

.empty-trace {
  margin: auto 0;
  padding: 28px 16px;
  text-align: center;
  color: var(--kg-text-muted);
}

.empty-icon {
  font-size: 28px;
  margin-bottom: 8px;
}

.empty-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kg-text-secondary);
}

.empty-desc {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.6;
}
</style>
