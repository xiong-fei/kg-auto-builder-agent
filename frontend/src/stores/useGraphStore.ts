import { ref } from 'vue'
import { defineStore } from 'pinia'
import { graphApi } from '@/api/graph'
import type { GraphEdge, GraphNode, GraphQaResponse } from '@/types/kg'

export interface QaHistoryItem {
  id: string
  question: string
  response?: GraphQaResponse
  loading: boolean
  error?: string
  createdAt: string
}

export const useGraphStore = defineStore('graph', () => {
  const nodes = ref<GraphNode[]>([])
  const edges = ref<GraphEdge[]>([])
  const stats = ref({
    nodeCount: 0,
    edgeCount: 0,
    labelCounts: {} as Record<string, number>,
    relTypeCounts: {} as Record<string, number>
  })
  const loadingOverview = ref(false)
  const expandingNodeId = ref<string | null>(null)

  const selectedNode = ref<GraphNode | null>(null)
  const activeLabels = ref<string[]>([])
  const searchQuery = ref('')

  const highlightNodeKeys = ref<string[]>([])
  const highlightEdgeKeys = ref<string[]>([])

  const qaHistory = ref<QaHistoryItem[]>([])
  const askingQa = ref(false)

  async function loadOverview(projectId: number, limit = 200) {
    loadingOverview.value = true
    try {
      const res = await graphApi.getOverview(projectId, limit)
      nodes.value = res.nodes ?? []
      edges.value = res.edges ?? []
      stats.value = res.stats ?? {
        nodeCount: nodes.value.length,
        edgeCount: edges.value.length,
        labelCounts: {},
        relTypeCounts: {}
      }
      const allLabels = Object.keys(stats.value.labelCounts || {})
      if (allLabels.length === 0) {
        const derived = Array.from(new Set(nodes.value.map((n) => n.label).filter(Boolean)))
        activeLabels.value = derived
      } else {
        activeLabels.value = allLabels
      }
    } finally {
      loadingOverview.value = false
    }
  }

  async function expandNode(projectId: number, nodeId: string, hops = 1) {
    expandingNodeId.value = nodeId
    try {
      const res = await graphApi.expandNode(projectId, nodeId, hops)
      const existingNodeIds = new Set(nodes.value.map((n) => n.id))
      const addedNodes: GraphNode[] = []
      for (const n of res.nodes ?? []) {
        if (!existingNodeIds.has(n.id)) {
          existingNodeIds.add(n.id)
          nodes.value.push(n)
          addedNodes.push(n)
          if (n.label && !activeLabels.value.includes(n.label)) {
            activeLabels.value.push(n.label)
          }
        }
      }
      const existingEdgeIds = new Set(edges.value.map((e) => e.id))
      const addedEdges: GraphEdge[] = []
      for (const e of res.edges ?? []) {
        if (!existingEdgeIds.has(e.id)) {
          existingEdgeIds.add(e.id)
          edges.value.push(e)
          addedEdges.push(e)
        }
      }
      return { addedNodes, addedEdges }
    } finally {
      expandingNodeId.value = null
    }
  }

  async function askQuestion(projectId: number, question: string) {
    const trimmed = question.trim()
    if (!trimmed) return
    const item: QaHistoryItem = {
      id: `qa_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      question: trimmed,
      loading: true,
      createdAt: new Date().toISOString()
    }
    qaHistory.value.push(item)
    askingQa.value = true
    try {
      const res = await graphApi.askQa(projectId, {
        question: trimmed,
        topK: 5,
        maxHops: 2
      })
      item.response = res
      item.loading = false
      applyHighlights(res.highlightedNodeKeys, res.highlightedEdgeKeys)
      return res
    } catch (err) {
      item.loading = false
      item.error = err instanceof Error ? err.message : '问答请求失败，请稍后重试'
      throw err
    } finally {
      askingQa.value = false
    }
  }

  function applyHighlights(nodeKeys: string[], edgeKeys: string[]) {
    highlightNodeKeys.value = Array.from(new Set(nodeKeys))
    highlightEdgeKeys.value = Array.from(new Set(edgeKeys))
  }

  function clearHighlights() {
    highlightNodeKeys.value = []
    highlightEdgeKeys.value = []
  }

  function reset() {
    nodes.value = []
    edges.value = []
    selectedNode.value = null
    highlightNodeKeys.value = []
    highlightEdgeKeys.value = []
    qaHistory.value = []
  }

  return {
    nodes,
    edges,
    stats,
    loadingOverview,
    expandingNodeId,
    selectedNode,
    activeLabels,
    searchQuery,
    highlightNodeKeys,
    highlightEdgeKeys,
    qaHistory,
    askingQa,
    loadOverview,
    expandNode,
    askQuestion,
    applyHighlights,
    clearHighlights,
    reset
  }
})
