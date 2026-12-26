<script setup lang="ts">
import { computed } from 'vue'
import {
  InfoFilled,
  WarningFilled,
  CircleCloseFilled,
  SuccessFilled
} from '@element-plus/icons-vue'

export interface StatusBannerProps {
  tone?: 'info' | 'warning' | 'danger' | 'success'
  message?: string
  statusText?: string
  reasonText?: string
  nextStepText?: string
  actionLabel?: string
  compact?: boolean
}

const props = withDefaults(defineProps<StatusBannerProps>(), {
  tone: 'info',
  compact: false
})

const emit = defineEmits<{
  action: []
}>()

const displayMessage = computed(() => {
  if (props.message) return props.message
  const parts = [props.statusText, props.reasonText, props.nextStepText]
    .map((s) => s?.trim())
    .filter((s): s is string => Boolean(s))
  return parts.join('，')
})

const iconComp = computed(() => {
  if (props.tone === 'warning') return WarningFilled
  if (props.tone === 'danger') return CircleCloseFilled
  if (props.tone === 'success') return SuccessFilled
  return InfoFilled
})
</script>

<template>
  <div class="status-banner" :class="[`tone-${tone}`, { compact }]">
    <div class="banner-left">
      <el-icon class="banner-icon"><component :is="iconComp" /></el-icon>
      <span class="banner-text">{{ displayMessage }}</span>
    </div>
    <div v-if="actionLabel || $slots.actions" class="status-actions">
      <slot name="actions">
        <el-button
          size="small"
          :type="tone === 'danger' ? 'danger' : tone === 'warning' ? 'warning' : 'primary'"
          plain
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
  gap: 14px;
  padding: 9px 14px;
  border-radius: 10px;
  border: 1px solid var(--kg-border);
  background: #ffffff;
  font-size: 13px;
  line-height: 1.5;
}

.status-banner.compact {
  padding: 7px 12px;
  font-size: 12.5px;
}

.tone-info {
  background: #eff6ff;
  border-color: #dbeafe;
  color: #1e40af;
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
  border-color: #bbf7d0;
  color: #065f46;
}

.banner-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}

.banner-icon {
  font-size: 15px;
  flex-shrink: 0;
}

.banner-text {
  font-weight: 500;
}

.status-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
</style>
