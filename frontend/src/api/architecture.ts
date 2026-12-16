import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type EndpointView = Schemas['EndpointView']
export type RequestShape = Schemas['RequestShape']
export type RequestParameter = Schemas['RequestParameter']
export type FlowView = Schemas['FlowView']
export type FlowNode = Schemas['FlowNode']
export type FlowEdge = Schemas['FlowEdge']
export type DependencyView = Schemas['DependencyView']
export type DependencyUnit = Schemas['DependencyUnit']
export type DependencyCell = Schemas['DependencyCell']
export type DependencyCycle = Schemas['DependencyCycle']
export type DependencyEvidence = Schemas['DependencyEvidence']
export type DependencyLevel = 'MODULE' | 'PACKAGE' | 'TYPE'

// Snapshots are immutable, so every architecture view can be cached for the whole session.

export function useEndpoints(snapshotId: string) {
  return useQuery({
    queryKey: ['architecture', snapshotId, 'endpoints'],
    queryFn: () =>
      unwrap(api.GET('/api/v1/snapshots/{snapshotId}/endpoints', { params: { path: { snapshotId } } })),
    staleTime: Infinity,
  })
}

export function useRequestShape(snapshotId: string, endpointId: number) {
  return useQuery({
    queryKey: ['architecture', snapshotId, 'request', endpointId],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/endpoints/{endpointId}/request', {
          params: { path: { snapshotId, endpointId } },
        }),
      ),
    staleTime: Infinity,
  })
}

export function useFlow(snapshotId: string, endpointId: number | null, steps = 6) {
  return useQuery({
    queryKey: ['architecture', snapshotId, 'flow', endpointId, steps],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/endpoints/{endpointId}/flow', {
          params: { path: { snapshotId, endpointId: endpointId! }, query: { steps } },
        }),
      ),
    enabled: endpointId !== null,
    staleTime: Infinity,
  })
}

/** @param scope a module/package id, 'all' for the whole project (type level, refused by the server when too large) */
export function useDependencies(
  snapshotId: string,
  level: DependencyLevel,
  scope: number | 'all' | null,
  includeTests: boolean,
) {
  return useQuery({
    queryKey: ['architecture', snapshotId, 'dependencies', level, scope, includeTests],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/dependencies', {
          params: { path: { snapshotId }, query: { level, scope: typeof scope === 'number' ? scope : undefined, includeTests } },
        }),
      ),
    // The type level needs an explicit choice (a package, or the whole project) before anything is requested.
    enabled: level !== 'TYPE' || scope !== null,
    placeholderData: keepPreviousData,
    staleTime: Infinity,
    retry: false,
  })
}

export function useDependencyEvidence(
  snapshotId: string,
  cell: { source: number; target: number } | null,
  includeTests: boolean,
) {
  const size = 50
  return useInfiniteQuery({
    queryKey: ['architecture', snapshotId, 'evidence', cell?.source, cell?.target, includeTests],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/dependencies/evidence', {
          params: {
            path: { snapshotId },
            query: { source: cell!.source, target: cell!.target, includeTests, page: pageParam, size },
          },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => ((last.page + 1) * last.size < last.total ? last.page + 1 : undefined),
    enabled: cell !== null,
    staleTime: Infinity,
  })
}
