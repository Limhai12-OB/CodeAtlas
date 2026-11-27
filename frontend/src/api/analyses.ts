import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'
import { ApiError, api, fetchCsrf, resetCsrf, unwrap, type Problem, type Schemas } from './http'
import { projectQueryKey, projectsQueryKey } from './projects'

export type SnapshotView = Schemas['SnapshotView']
export type SnapshotDetail = Schemas['SnapshotDetail']
export type InventorySummary = Schemas['InventorySummary']
export type SnapshotStatus = SnapshotView['status']
export type StartedAnalysis = Schemas['StartedAnalysis']

export const historyQueryKey = (projectId: string) => ['projects', projectId, 'analyses'] as const
export const snapshotQueryKey = (snapshotId: string) => ['snapshots', snapshotId] as const

export const isActive = (status: SnapshotStatus) => status === 'QUEUED' || status === 'RUNNING'

const supportsEventSource = () => typeof window !== 'undefined' && 'EventSource' in window

export function useAnalysisHistory(projectId: string) {
  return useQuery({
    queryKey: historyQueryKey(projectId),
    queryFn: () =>
      unwrap(api.GET('/api/v1/projects/{projectId}/analyses', { params: { path: { projectId } } })),
    // Without SSE (very old browsers, tests), fall back to polling while something is running.
    refetchInterval: (query) =>
      !supportsEventSource() && query.state.data?.some((s) => isActive(s.status)) ? 1500 : false,
  })
}

export function useSnapshot(snapshotId: string | undefined) {
  return useQuery({
    queryKey: snapshotQueryKey(snapshotId ?? ''),
    queryFn: () =>
      unwrap(api.GET('/api/v1/snapshots/{snapshotId}', { params: { path: { snapshotId: snapshotId! } } })),
    enabled: !!snapshotId,
    refetchInterval: (query) =>
      !supportsEventSource() && query.state.data && isActive(query.state.data.snapshot.status) ? 1500 : false,
  })
}

function afterStart(queryClient: QueryClient, started: StartedAnalysis) {
  void queryClient.invalidateQueries({ queryKey: historyQueryKey(started.projectId) })
  void queryClient.invalidateQueries({ queryKey: projectsQueryKey })
}

export function useStartAnalysis() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ projectId, ref }: { projectId: string; ref?: string }) =>
      unwrap(
        api.POST('/api/v1/projects/{projectId}/analyses', {
          params: { path: { projectId } },
          body: ref ? { ref } : {},
        }),
      ),
    onSuccess: (started) => afterStart(queryClient, started),
  })
}

export function useCancelAnalysis() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (snapshotId: string) =>
      unwrap(api.POST('/api/v1/snapshots/{snapshotId}/cancel', { params: { path: { snapshotId } } })),
    onSuccess: (view) => applySnapshotView(queryClient, view),
  })
}

/** Writes a fresh {@link SnapshotView} into every cache entry that shows it. */
export function applySnapshotView(queryClient: QueryClient, view: SnapshotView) {
  queryClient.setQueryData<SnapshotView[]>(historyQueryKey(view.projectId), (list) =>
    list?.map((s) => (s.id === view.id ? view : s)),
  )
  queryClient.setQueryData<SnapshotDetail>(snapshotQueryKey(view.id), (detail) =>
    detail ? { ...detail, snapshot: view } : detail,
  )
}

/**
 * Live updates for one snapshot over Server-Sent Events. On the terminal event the detail (with its
 * summary) and the project views are refetched; the server then closes the stream.
 */
export function useSnapshotEvents(snapshot: SnapshotView | undefined) {
  const queryClient = useQueryClient()
  const id = snapshot?.id
  const active = snapshot ? isActive(snapshot.status) : false

  useEffect(() => {
    if (!id || !active || !supportsEventSource()) return
    const source = new EventSource(`/api/v1/snapshots/${id}/events`)
    source.addEventListener('snapshot', (event) => {
      const view = JSON.parse((event as MessageEvent<string>).data) as SnapshotView
      applySnapshotView(queryClient, view)
      if (!isActive(view.status)) {
        source.close()
        void queryClient.invalidateQueries({ queryKey: snapshotQueryKey(view.id) })
        void queryClient.invalidateQueries({ queryKey: historyQueryKey(view.projectId) })
        void queryClient.invalidateQueries({ queryKey: projectQueryKey(view.projectId) })
        void queryClient.invalidateQueries({ queryKey: projectsQueryKey, exact: true })
      }
    })
    // EventSource reconnects by itself on network errors; nothing else to do here.
    return () => source.close()
  }, [id, active, queryClient])
}

/**
 * Multipart upload with progress (fetch cannot report upload progress). Sends the session CSRF token
 * like every other mutating request.
 */
export async function uploadArchive(
  url: string,
  form: FormData,
  onProgress: (fraction: number) => void,
): Promise<StartedAnalysis> {
  const token = await fetchCsrf()
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', url)
    xhr.setRequestHeader(token.headerName, token.token)
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) onProgress(e.loaded / e.total)
    }
    xhr.onload = () => {
      const body = parseJson(xhr.responseText)
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(body as StartedAnalysis)
      } else {
        if (xhr.status === 403) resetCsrf()
        reject(new ApiError(xhr.status, (body as Problem | null) ?? null))
      }
    }
    xhr.onerror = () => reject(new ApiError(0, { detail: 'Upload failed: network error' }))
    xhr.send(form)
  })
}

export function useUploadArchive() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { url: string; form: FormData; onProgress: (fraction: number) => void }) =>
      uploadArchive(args.url, args.form, args.onProgress),
    onSuccess: (started) => afterStart(queryClient, started),
  })
}

function parseJson(text: string): unknown {
  if (!text) return null
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}
