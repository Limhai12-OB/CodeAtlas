import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from './http'

export type GraphView = Schemas['GraphView']
export type ViewNode = Schemas['ViewNode']
export type ViewEdge = Schemas['ViewEdge']
export type ViewRequest = Schemas['ViewRequest']
export type NodeDetail = Schemas['NodeDetail']
export type NodeSummary = Schemas['NodeSummary']
export type Relation = Schemas['Relation']
export type FileContent = Schemas['FileContent']

/** Relationship kinds shown on the explorer canvas (EXPOSES and MAPS_TO lead to endpoints/tables, which it does not show). */
export type EdgeKind = 'CALLS' | 'REFERENCES' | 'IMPORTS' | 'EXTENDS' | 'IMPLEMENTS' | 'INJECTS' | 'ASSOCIATES'
export type Direction = 'out' | 'in'

const path = (snapshotId: string) => ({ params: { path: { snapshotId } } })

/** Explorer projection. Keeps the previous view on screen while the next one loads (no flashing). */
export function useGraphView(snapshotId: string | undefined, request: Required<ViewRequest>) {
  return useQuery({
    queryKey: ['graph', snapshotId, 'view', request],
    queryFn: () =>
      unwrap(api.POST('/api/v1/snapshots/{snapshotId}/graph/view', { ...path(snapshotId!), body: request })),
    enabled: !!snapshotId,
    placeholderData: keepPreviousData,
    staleTime: Infinity, // snapshots are immutable
  })
}

/** Library groups (negative ids) are client-side aggregates without a detail endpoint. */
export function useNodeDetail(snapshotId: string | undefined, nodeId: number | null) {
  return useQuery({
    queryKey: ['graph', snapshotId, 'node', nodeId],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/nodes/{nodeId}', {
          params: { path: { snapshotId: snapshotId!, nodeId: nodeId! } },
        }),
      ),
    enabled: !!snapshotId && nodeId !== null && nodeId > 0,
    staleTime: Infinity,
  })
}

export function useRelations(
  snapshotId: string | undefined,
  nodeId: number | null,
  direction: Direction,
  kinds: string[],
) {
  const size = 50
  return useInfiniteQuery({
    queryKey: ['graph', snapshotId, 'relations', nodeId, direction, kinds],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/nodes/{nodeId}/relations', {
          params: {
            path: { snapshotId: snapshotId!, nodeId: nodeId! },
            query: { direction, kinds: kinds.length ? kinds.join(',') : undefined, page: pageParam, size },
          },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => ((last.page + 1) * last.size < last.total ? last.page + 1 : undefined),
    enabled: !!snapshotId && nodeId !== null && nodeId > 0,
    staleTime: Infinity,
  })
}

export function useSymbolSearch(snapshotId: string | undefined, query: string) {
  const q = query.trim()
  return useQuery({
    queryKey: ['graph', snapshotId, 'search', q],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/search', {
          params: { path: { snapshotId: snapshotId! }, query: { q, limit: 20 } },
        }),
      ),
    enabled: !!snapshotId && q.length >= 2,
    placeholderData: keepPreviousData,
    staleTime: Infinity,
  })
}

export function useFileContent(snapshotId: string | undefined, file: string | null, from?: number, to?: number) {
  return useQuery({
    queryKey: ['graph', snapshotId, 'content', file, from, to],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/snapshots/{snapshotId}/files/content', {
          params: { path: { snapshotId: snapshotId! }, query: { path: file!, from, to } },
        }),
      ),
    enabled: !!snapshotId && !!file,
    staleTime: Infinity,
  })
}

/** Ancestors of a node (for "reveal in graph"): fetched on demand, outside React Query's hooks. */
export async function fetchNodeDetail(snapshotId: string, nodeId: number): Promise<NodeDetail> {
  return unwrap(
    api.GET('/api/v1/snapshots/{snapshotId}/nodes/{nodeId}', { params: { path: { snapshotId, nodeId } } }),
  )
}
