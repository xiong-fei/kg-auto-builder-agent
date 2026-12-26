import { request } from '@/api/http'
import type {
  CreateProjectReq,
  ExtractionProfile,
  ExtractionProfileSaveRes,
  ProjectSummary
} from '@/types/kg'

export const projectApi = {
  list() {
    return request<ProjectSummary[]>({
      method: 'GET',
      url: '/projects'
    })
  },

  create(payload: CreateProjectReq) {
    return request<ProjectSummary>({
      method: 'POST',
      url: '/projects',
      data: payload
    })
  },

  remove(projectId: number) {
    return request<{ deletedProjectId: number }>({
      method: 'DELETE',
      url: `/projects/${projectId}`
    })
  },

  getExtractionProfile(projectId: number) {
    return request<ExtractionProfile>({
      method: 'GET',
      url: `/projects/${projectId}/extraction-profile`
    })
  },

  saveExtractionProfile(projectId: number, profile: ExtractionProfile) {
    return request<ExtractionProfileSaveRes>({
      method: 'PUT',
      url: `/projects/${projectId}/extraction-profile`,
      data: profile
    })
  }
}
