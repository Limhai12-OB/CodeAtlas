import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type ProjectSummary = Schemas['ProjectSummary']
export type CreateProjectRequest = Schemas['CreateProjectRequest']
export type UpdateProjectRequest = Schemas['UpdateProjectRequest']
export type Capabilities = Schemas['Capabilities']

export const projectsQueryKey = ['projects'] as const
export const projectQueryKey = (id: string) => ['projects', id] as const

export function useProjects() {
  return useQuery({
    queryKey: projectsQueryKey,
    queryFn: () => unwrap(api.GET('/api/v1/projects')),
  })
}

export function useProject(projectId: string | undefined) {
  return useQuery({
    queryKey: projectQueryKey(projectId ?? ''),
    queryFn: () => unwrap(api.GET('/api/v1/projects/{projectId}', { params: { path: { projectId: projectId! } } })),
    enabled: !!projectId,
  })
}

export function useCreateProject() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: CreateProjectRequest) => unwrap(api.POST('/api/v1/projects', { body })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: projectsQueryKey }),
  })
}

export function useUpdateProject(projectId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: UpdateProjectRequest) =>
      unwrap(api.PATCH('/api/v1/projects/{projectId}', { params: { path: { projectId } }, body })),
    onSuccess: (project) => {
      queryClient.setQueryData(projectQueryKey(projectId), project)
      void queryClient.invalidateQueries({ queryKey: projectsQueryKey, exact: true })
    },
  })
}

export function useDeleteProject() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (projectId: string) =>
      unwrap(api.DELETE('/api/v1/projects/{projectId}', { params: { path: { projectId } } })),
    onSuccess: (_, projectId) => {
      queryClient.removeQueries({ queryKey: projectQueryKey(projectId) })
      void queryClient.invalidateQueries({ queryKey: projectsQueryKey, exact: true })
    },
  })
}

export function useCapabilities() {
  return useQuery({
    queryKey: ['ingestion', 'capabilities'],
    queryFn: () => unwrap(api.GET('/api/v1/ingestion/capabilities')),
    staleTime: Infinity,
  })
}
