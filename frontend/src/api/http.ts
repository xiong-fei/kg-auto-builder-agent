import axios, { AxiosError, type AxiosRequestConfig } from 'axios'
import type { ApiResponse } from '@/types/kg'

export class ApiError extends Error {
  code: number
  rawMessage: string

  constructor(code: number, message: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.rawMessage = message
  }
}

export const http = axios.create({
  baseURL: '/api',
  timeout: 120000,
  headers: {
    'Content-Type': 'application/json'
  }
})

function formatFriendlyError(code: number, serverMsg?: string): string {
  if (serverMsg && serverMsg.trim()) {
    return serverMsg.trim()
  }
  if (code === 0 || code === 502 || code === 503 || code === 504) {
    return '📍 当前状态：暂未连接到后端构建服务 | 🔍 原因：本地 8090 端口未就绪或请求超时 | 🧭 下一步：请确认 Spring Boot 后端已启动后重试'
  }
  if (code === 409) {
    return '📍 当前状态：操作被工作流护栏拦截 | 🔍 原因：当前阶段尚未通过校验或状态已变更 | 🧭 下一步：请先执行校验或刷新当前任务状态'
  }
  if (code === 404) {
    return '📍 当前状态：目标资源不存在 | 🔍 原因：项目、文档或任务可能已被删除 | 🧭 下一步：请重新选择项目或新建构建任务'
  }
  return `📍 当前状态：请求执行失败（状态码 ${code}） | 🔍 原因：服务端返回异常 | 🧭 下一步：请检查输入参数或查看 Agent 轨迹排查`
}

export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  try {
    const res = await http.request<ApiResponse<T> | T>(config)
    const body = res.data as ApiResponse<T>
    if (body && typeof body === 'object' && 'code' in body && 'data' in body) {
      if (body.code === 200 || body.code === 0) {
        return body.data
      }
      throw new ApiError(body.code, formatFriendlyError(body.code, body.message))
    }
    return res.data as T
  } catch (err) {
    if (err instanceof ApiError) {
      throw err
    }
    const axErr = err as AxiosError<Partial<ApiResponse<unknown>>>
    const status = axErr.response?.status ?? 0
    const serverMsg = axErr.response?.data?.message || axErr.message
    throw new ApiError(status, formatFriendlyError(status, status === 0 ? undefined : serverMsg))
  }
}
