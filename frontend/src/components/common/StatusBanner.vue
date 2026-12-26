<script setup lang="ts">
export interface StatusBannerProps {
  tone?: 'info' | 'warning' | 'danger' | 'success'
  statusText: string
  reasonText: string
  nextStepText: string
  actionLabel?: string
  compact?: boolean
}

withDefaults(defineProps<StatusBannerProps>(), {
  tone: 'info',
  compact: false
})

const emit = defineEmits<{
  action: []
}>()
</script>

<template>
  <div class="status-banner" :class="[`tone-${tone}`, { compact }]">
    <div class="status-items">
      <div class="status-item">
        <span class="tag">📍 当前状态</span>
        <span class="text strong">{{ statusText }}</span>
      </div>
      <div class="status-item">
        <span class="tag">🔍 原因</span>
        <span class="text">{{ reasonText }}</span>
      </div>
      <div class="status-item">
        <span class="tag">🧭 下一步</span>
        <span class="text">{{ nextStepText }}</span>
      </div>
    </div>
    <div v-if="actionLabel || $slots.actions" class="status-actions">
      <slot name="actions">
        <el-button
          size="small"
          :type="tone === 'danger' ? 'danger' : tone === 'warning' ? 'warning' : 'primary'"
          @click="emit('action')"
        >
          {{ actionLabel }}
        </el-button>
      </slot>
    </div>
  </div>
</template>

<style scoped>
.status-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 10px 14px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  font-size: 13px;
  line-height: 1.5;
}

.status-banner.compact {
  padding: 8px 12px;
  font-size: 12px;
}

.tone-info {
  background: #eff6ff;
  border-color: #bfdbfe;
  color: #1e3a8a;
}

.tone-warning {
  background: #fffbeb;
  border-color: #fde68a;
  color: #92400e;
}

.tone-danger {
  background: #fef2f2;
  border-color: #fecaca;
  color: #991b1b;
}

.tone-success {
  background: #ecfdf5;
  border-color: #a7f3d0;
  color: #065f46;
}

.status-items {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 18px;
  flex: 1;
  min-width: 0;
}

.status-item {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
}

.tag {
  font-weight: 600;
  opacity: 0.9;
  white-space: nowrap;
}

.text.strong {
  font-weight: 600;
}

.status-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
</style>
