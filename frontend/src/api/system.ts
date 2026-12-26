import { request } from '@/api/http'
import type {
  LlmConfigUpdateReq,
  LlmConfigVO,
  McpCallResult,
  McpToolDef,
  SystemMetricsVO
} from '@/types/kg'

export const systemApi = {
  getHealth() {
    return request<Record<string, unknown>>({
      method: 'GET',
      url: '/health'
    })
  },

  getLlmConfig() {
    return request<LlmConfigVO>({
      method: 'GET',
      url: '/system/llm-config'
    })
  },

  updateLlmConfig(payload: LlmConfigUpdateReq) {
    return request<LlmConfigVO>({
      method: 'PUT',
      url: '/system/llm-config',
      data: payload
    })
  },

  getMetrics(projectId?: number) {
    return request<SystemMetricsVO>({
      method: 'GET',
      url: '/system/metrics',
      params: projectId ? { projectId } : undefined
    })
  },

  listMcpTools() {
    return request<McpToolDef[]>({
      method: 'GET',
      url: '/mcp/tools'
    })
  },

  callMcpTool(toolName: string, args: Record<string, unknown>) {
    return request<McpCallResult>({
      method: 'POST',
      url: '/mcp/call',
      data: {
        toolName,
        name: toolName,
        arguments: args
      }
    })
  }
}
