import { request } from '@/api/http'
import type { DocumentChunkVO, DocumentVO } from '@/types/kg'

export const documentApi = {
  list(projectId: number) {
    return request<DocumentVO[]>({
      method: 'GET',
      url: `/projects/${projectId}/documents`
    })
  },

  upload(projectId: number, files: File[]) {
    const formData = new FormData()
    files.forEach((file) => formData.append('files', file))
    return request<DocumentVO[]>({
      method: 'POST',
      url: `/projects/${projectId}/documents/upload`,
      data: formData,
      headers: {
        'Content-Type': 'multipart/form-data'
      }
    })
  },

  loadSamples(projectId: number) {
    return request<DocumentVO[]>({
      method: 'POST',
      url: `/projects/${projectId}/documents/load-samples`
    })
  },

  listChunks(docId: number, params?: { chunkIndex?: number; page?: number }) {
    return request<DocumentChunkVO[]>({
      method: 'GET',
      url: `/documents/${docId}/chunks`,
      params
    })
  }
}
