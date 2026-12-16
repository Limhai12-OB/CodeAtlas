import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type TestTargets = Schemas['TestTargets']
export type TestRunView = Schemas['TestRunView']
export type TestRunDetail = Schemas['TestRunDetail']
export type TestResultView = Schemas['TestResultView']
export type Outcome = TestResultView['outcome']
export type StartTestRun = Schemas['StartTestRun']

const runsKey = (snapshotId: string) => ['testing', snapshotId, 'runs'] as const
const runKey = (snapshotId: string, runId: string) => ['testing', snapshotId, 'runs', runId] as const

/** While a run is in progress its results are polled; the server sends no events for endpoint tests. */
const POLL_MS = 1000

export function useTestTargets() {
  return useQuery({
    queryKey: ['testing', 'targets'],
    queryFn: () => unwrap(api.GET('/api/v1/testing/targets')),
    staleTime: 60_000,
  })
}

export function useTestRuns(snapshotId: string) {
  return useQuery({
    queryKey: runsKey(snapshotId),
    queryFn: () =>
      unwrap(api.GET('/api/v1/snapshots/{snapshotId}/test-runs', { params: { path: { snapshotId } } })),
    refetchInterval: (query) => (query.state.data?.some((r) => r.status === 'RUNNING') ? POLL_MS : false),
  })
}

export function useTestRun(snapshotId: string, runId: string | null) {
  const queryClient = useQueryClient()
  return useQuery({
    queryKey: runKey(snapshotId, runId ?? ''),
    queryFn: async () => {
      const detail = await unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/test-runs/{runId}', { params: { path: { snapshotId, runId: runId! } } }),
      )
      if (detail.run.status !== 'RUNNING') void queryClient.invalidateQueries({ queryKey: runsKey(snapshotId), exact: true })
      return detail
    },
    enabled: runId !== null,
    refetchInterval: (query) => (query.state.data?.run.status === 'RUNNING' ? POLL_MS : false),
  })
}

export function useStartTestRun(snapshotId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: StartTestRun) =>
      unwrap(api.POST('/api/v1/snapshots/{snapshotId}/test-runs', { params: { path: { snapshotId } }, body })),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: runsKey(snapshotId), exact: true }),
  })
}

export function useCancelTestRun(snapshotId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (runId: string) =>
      unwrap(
        api.POST('/api/v1/snapshots/{snapshotId}/test-runs/{runId}/cancel', { params: { path: { snapshotId, runId } } }),
      ),
    onSuccess: (run) => void queryClient.invalidateQueries({ queryKey: runKey(snapshotId, run.id) }),
  })
}
