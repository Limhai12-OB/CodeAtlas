import { useCallback, useMemo } from 'react'
import { useSearchParams } from 'react-router'
import { create } from 'zustand'
import type { EdgeKind } from '@/api/graph'

/*
 * Explorer state lives in two places:
 *  - the expanded set, per snapshot, in localStorage (it can be large and is personal working state);
 *  - selection, filters and layout direction in the URL, so a view can be bookmarked and shared.
 */

const storageKey = (snapshotId: string) => `codeatlas.explorer.${snapshotId}`

interface Stored {
  expanded: number[]
  initialized: boolean
}

function load(snapshotId: string): Stored {
  try {
    const raw = localStorage.getItem(storageKey(snapshotId))
    if (raw) {
      const parsed = JSON.parse(raw) as Stored
      if (Array.isArray(parsed.expanded)) return { expanded: parsed.expanded, initialized: !!parsed.initialized }
    }
  } catch {
    /* ignore corrupt state */
  }
  return { expanded: [], initialized: false }
}

interface ExplorerStore {
  snapshotId: string | null
  expanded: number[]
  /** Default expansion (open the modules) has been applied for this snapshot. */
  initialized: boolean
  open: (snapshotId: string) => void
  toggle: (id: number) => void
  expand: (ids: number[]) => void
  collapse: (id: number) => void
  markInitialized: () => void
  reset: () => void
}

function persist(state: Pick<ExplorerStore, 'snapshotId' | 'expanded' | 'initialized'>) {
  if (!state.snapshotId) return
  localStorage.setItem(
    storageKey(state.snapshotId),
    JSON.stringify({ expanded: state.expanded, initialized: state.initialized }),
  )
}

export const useExplorerStore = create<ExplorerStore>()((set, get) => ({
  snapshotId: null,
  expanded: [],
  initialized: false,
  open: (snapshotId) => {
    if (get().snapshotId === snapshotId) return
    set({ snapshotId, ...load(snapshotId) })
  },
  toggle: (id) => {
    const { expanded } = get()
    const next = expanded.includes(id) ? expanded.filter((e) => e !== id) : [...expanded, id]
    set({ expanded: next })
    persist({ ...get(), expanded: next })
  },
  expand: (ids) => {
    const current = new Set(get().expanded)
    const added = ids.filter((id) => id > 0 && !current.has(id))
    if (added.length === 0) return
    const next = [...get().expanded, ...added]
    set({ expanded: next })
    persist({ ...get(), expanded: next })
  },
  collapse: (id) => {
    const next = get().expanded.filter((e) => e !== id)
    set({ expanded: next })
    persist({ ...get(), expanded: next })
  },
  markInitialized: () => {
    set({ initialized: true })
    persist({ ...get(), initialized: true })
  },
  reset: () => {
    set({ expanded: [], initialized: false })
    persist({ ...get(), expanded: [], initialized: false })
  },
}))

export const ALL_EDGE_KINDS: EdgeKind[] = [
  'CALLS',
  'REFERENCES',
  'EXTENDS',
  'IMPLEMENTS',
  'INJECTS',
  'ASSOCIATES',
  'IMPORTS',
]
/** Imports mostly duplicate references and add noise, so they start hidden. */
export const DEFAULT_EDGE_KINDS: EdgeKind[] = ALL_EDGE_KINDS.filter((k) => k !== 'IMPORTS')

export type LayoutDirection = 'RIGHT' | 'DOWN'

/** A relationship line on the canvas, identified by the two visible nodes it connects. */
export interface EdgeRef {
  source: number
  target: number
}

export interface ExplorerParams {
  snapshot: string | null
  node: number | null
  /** Selected relationship line (mutually exclusive with {@link node}). */
  edge: EdgeRef | null
  edges: EdgeKind[]
  tests: boolean
  libs: boolean
  dir: LayoutDirection
}

export function useExplorerParams() {
  const [search, setSearch] = useSearchParams()

  const params: ExplorerParams = useMemo(() => {
    const edges = search.get('edges')
    const node = Number(search.get('node'))
    const edge = search.get('edge')?.match(/^(-?\d+)_(-?\d+)$/)
    return {
      snapshot: search.get('snapshot'),
      node: search.get('node') !== null && Number.isFinite(node) ? node : null,
      edge: edge ? { source: Number(edge[1]), target: Number(edge[2]) } : null,
      edges:
        edges === null
          ? DEFAULT_EDGE_KINDS
          : (edges.split(',').filter((k) => ALL_EDGE_KINDS.includes(k as EdgeKind)) as EdgeKind[]),
      tests: search.get('tests') === '1',
      libs: search.get('libs') === '1',
      dir: search.get('dir') === 'DOWN' ? 'DOWN' : 'RIGHT',
    }
  }, [search])

  const update = useCallback(
    (patch: Partial<ExplorerParams>) => {
      setSearch(
        (prev) => {
          const next = new URLSearchParams(prev)
          const setOrDelete = (key: string, value: string | null) =>
            value === null ? next.delete(key) : next.set(key, value)
          if ('snapshot' in patch) setOrDelete('snapshot', patch.snapshot ?? null)
          if ('node' in patch) setOrDelete('node', patch.node === null || patch.node === undefined ? null : String(patch.node))
          if ('edge' in patch) setOrDelete('edge', patch.edge ? `${patch.edge.source}_${patch.edge.target}` : null)
          if (patch.edges) {
            const same = patch.edges.length === DEFAULT_EDGE_KINDS.length && patch.edges.every((k) => DEFAULT_EDGE_KINDS.includes(k))
            setOrDelete('edges', same ? null : patch.edges.join(','))
          }
          if ('tests' in patch) setOrDelete('tests', patch.tests ? '1' : null)
          if ('libs' in patch) setOrDelete('libs', patch.libs ? '1' : null)
          if (patch.dir) setOrDelete('dir', patch.dir === 'DOWN' ? 'DOWN' : null)
          return next
        },
        { replace: true },
      )
    },
    [setSearch],
  )

  return [params, update] as const
}
