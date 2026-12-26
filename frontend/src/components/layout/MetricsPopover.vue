<script setup lang="ts">
import { computed, ref } from 'vue'
import { Refresh, Link } from '@element-plus/icons-vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'

const store = useWorkbenchStore()
const visible = ref(false)

const neo4jOk = computed(() => store.metrics?.neo4j?.connected ?? false)
const pgOk = computed(() => store.metrics?.pgvector?.connected ?? false)
const allOk = computed(() => neo4jOk.value && pgOk.value)

const browserUrl = computed(() => store.metrics?.neo4j?.browserUrl || 'http://localhost:7474')

function handleRefresh() {
  void store.refreshMetrics()
}

function close() {
  visible.value = false
}

defineExpose({ close })
</script>

<template>
  <el-popover v-model:visible="visible" placement="bottom-end" :width="340" trigger="click">
    <template #reference>
      <button class="metric-chip" :class="{ ok: allOk, warn: !allOk }" type="button">
        <span class="dot" :class="{ green: allOk, amber: !allOk }" />
        <span class="chip-label">双库实证</span>
        <span v-if="store.metrics" class="chip-count kg-mono">
          {{ store.metrics.neo4j.nodeCount }}N / {{ store.metrics.pgvector.chunkCount }}C
        </span>
      </button>
    </template>

    <div class="metrics-panel">
      <div class="panel-header">
        <div>
          <div class="panel-title">🗄️ 真库实证指标</div>
          <div class="panel-sub">实时直连 Neo4j 5 与 PostgreSQL pgvector</div>
        </div>
        <el-button
          size="small"
          circle
          :icon="Refresh"
          :loading="store.systemLoading"
          title="刷新指标"
          @click="handleRefresh"
        />
      </div>

      <div class="db-card">
        <div class="db-card-head">
          <span class="db-name">Neo4j 图数据库</span>
          <el-tag size="small" :type="neo4jOk ? 'success' : 'danger'" effect="light">
            {{ neo4jOk ? '已连接' : '未连接' }}
          </el-tag>
        </div>
        <div class="stat-grid">
          <div class="stat-box">
            <div class="stat-val kg-mono">{{ store.metrics?.neo4j.nodeCount ?? 0 }}</div>
            <div class="stat-lbl">真实节点数</div>
          </div>
          <div class="stat-box">
            <div class="stat-val kg-mono">{{ store.metrics?.neo4j.edgeCount ?? 0 }}</div>
            <div class="stat-lbl">真实关系数</div>
          </div>
          <div class="stat-box">
            <div class="stat-val kg-mono">{{ store.metrics?.neo4j.constraintCount ?? 0 }}</div>
            <div class="stat-lbl">唯一约束数</div>
          </div>
        </div>
        <a
          class="neo4j-link"
          :href="browserUrl"
          target="_blank"
          rel="noopener noreferrer"
        >
          <el-icon><Link /></el-icon>
          <span>打开 Neo4j Browser ({{ browserUrl }})</span>
        </a>
      </div>

      <div class="db-card">
        <div class="db-card-head">
          <span class="db-name">PostgreSQL + pgvector</span>
          <el-tag size="small" :type="pgOk ? 'success' : 'danger'" effect="light">
            {{ pgOk ? '已连接' : '未连接' }}
          </el-tag>
        </div>
        <div class="stat-grid two-col">
          <div class="stat-box">
            <div class="stat-val kg-mono">{{ store.metrics?.pgvector.documentCount ?? 0 }}</div>
            <div class="stat-lbl">入库文档数</div>
          </div>
          <div class="stat-box">
            <div class="stat-val kg-mono">{{ store.metrics?.pgvector.chunkCount ?? 0 }}</div>
            <div class="stat-lbl">向量切片数</div>
          </div>
        </div>
        <div class="hnsw-row">
          <span class="hnsw-label">HNSW 索引：</span>
          <span class="hnsw-name kg-mono">{{ store.metrics?.pgvector.hnswIndexName || 'idx_kg_chunk_embedding_hnsw' }}</span>
        </div>
      </div>
    </div>
  </el-popover>
</template>

<style scoped>
.metric-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  color: var(--kg-text-primary);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.metric-chip:hover {
  border-color: var(--kg-primary);
  background: var(--kg-primary-soft);
}

.dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.dot.green {
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.2);
}

.dot.amber {
  background: #f59e0b;
  box-shadow: 0 0 0 3px rgba(245, 158, 11, 0.2);
}

.chip-label {
  font-weight: 500;
}

.chip-count {
  color: var(--kg-text-muted);
  font-size: 11px;
  padding-left: 4px;
  border-left: 1px solid var(--kg-border);
}

.metrics-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.panel-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
}

.panel-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--kg-text-primary);
}

.panel-sub {
  font-size: 12px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.db-card {
  background: #f8fafc;
  border: 1px solid var(--kg-border);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.db-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.db-name {
  font-weight: 600;
  font-size: 13px;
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

.stat-box {
  background: #ffffff;
  border: 1px solid var(--kg-border);
  border-radius: 8px;
  padding: 8px;
  text-align: center;
}

.stat-val {
  font-size: 16px;
  font-weight: 700;
  color: var(--kg-primary);
}

.stat-lbl {
  font-size: 11px;
  color: var(--kg-text-muted);
  margin-top: 2px;
}

.neo4j-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--kg-primary);
  text-decoration: none;
  font-weight: 500;
}

.neo4j-link:hover {
  text-decoration: underline;
}

.hnsw-row {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--kg-text-secondary);
}

.hnsw-name {
  color: var(--kg-ai-accent);
  background: #f5f3ff;
  padding: 2px 6px;
  border-radius: 4px;
}
</style>
