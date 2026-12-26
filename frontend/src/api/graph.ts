import { request } from '@/api/http'
import type { GraphExpandRes, GraphOverviewRes, GraphQaResponse } from '@/types/kg'

interface RawGraphQaResponse {
  answer?: string
  vectorHits?: GraphQaResponse['vectorHits']
  graphPaths?: GraphQaResponse['graphPaths']
  highlightNodeIds?: string[]
  highlightEdgeIds?: string[]
  highlightedNodeKeys?: string[]
  highlightedEdgeKeys?: string[]
  agentSteps?: GraphQaResponse['agentSteps']
}

export const graphApi = {
  getOverview(projectId: number, limit = 200) {
    return request<GraphOverviewRes>({
      method: 'GET',
      url: `/projects/${projectId}/graph/overview`,
      params: { limit }
    })
  },

  expandNode(projectId: number, nodeId: string, hops = 1) {
    return request<GraphExpandRes>({
      method: 'GET',
      url: `/projects/${projectId}/graph/expand`,
      params: { nodeId, hops }
    })
  },

  async askQa(projectId: number, payload: { question: string; topK?: number; maxHops?: number }) {
    const raw = await request<RawGraphQaResponse>({
      method: 'POST',
      url: `/projects/${projectId}/qa`,
      data: payload
    })
    const nodeKeys = Array.from(
      new Set([...(raw.highlightedNodeKeys ?? []), ...(raw.highlightNodeIds ?? [])])
    )
    const edgeKeys = Array.from(
      new Set([...(raw.highlightedEdgeKeys ?? []), ...(raw.highlightEdgeIds ?? [])])
    )
    const normalized: GraphQaResponse = {
      answer: raw.answer ?? '',
      vectorHits: raw.vectorHits ?? [],
      graphPaths: raw.graphPaths ?? [],
      highlightedNodeKeys: nodeKeys,
      highlightedEdgeKeys: edgeKeys,
      agentSteps: raw.agentSteps ?? []
    }
    return normalized
  }
}
