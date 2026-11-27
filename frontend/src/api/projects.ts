import { useQuery } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type ProjectSummary = Schemas['ProjectSummary']

export const projectsQueryKey = ['projects'] as const

export function useProjects() {
  return useQuery({
    queryKey: projectsQueryKey,
    queryFn: () => unwrap(api.GET('/api/v1/projects')),
  })
}
