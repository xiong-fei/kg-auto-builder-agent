<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'
import { useWorkbenchStore } from '@/stores/useWorkbenchStore'
import AppLayout from '@/components/layout/AppLayout.vue'
import Step1Documents from '@/views/Step1Documents.vue'
import Step2Schema from '@/views/Step2Schema.vue'
import Step3ExtractReview from '@/views/Step3ExtractReview.vue'
import Step4ExploreQA from '@/views/Step4ExploreQA.vue'

const store = useWorkbenchStore()

onMounted(() => {
  void store.initWorkbench()
})

onBeforeUnmount(() => {
  store.stopSseAndPolling()
})
</script>

<template>
  <AppLayout>
    <Step1Documents v-if="store.activeStep === 1" />
    <Step2Schema v-else-if="store.activeStep === 2" />
    <Step3ExtractReview v-else-if="store.activeStep === 3" />
    <Step4ExploreQA v-else />
  </AppLayout>
</template>
