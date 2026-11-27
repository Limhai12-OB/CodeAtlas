import { useQueryClient } from '@tanstack/react-query'
import { ReactFlowProvider } from '@xyflow/react'
import { Network } from 'lucide-react'
import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router'
import { useAnalysisHistory, type SnapshotView } from '@/api/analyses'
import { fetchNodeDetail, useGraphView, type GraphView, type NodeSummary } from '@/api/graph'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { ExplorerCanvas } from './canvas/ExplorerCanvas'
import { Inspector } from './Inspector'
import { computeLayout, type Layout } from './layout'
import { SearchDialog } from './SearchDialog'
import { Toolbar } from './Toolbar'
import { useExplorerParams, useExplorerStore, type LayoutDirection } from './state'

/** Architecture Explorer: picks the snapshot (latest completed by default) and hosts the explorer. */
export function ExplorerPage() {
  const { projectId } = useParams()
  const history = useAnalysisHistory(projectId!)
  const [params] = useExplorerParams()

  if (history.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (history.isError) return <ErrorState message={history.error.message} onRetry={() => history.refetch()} />

  const completed = history.data.filter((s) => s.status === 'COMPLETED')
  const snapshot = completed.find((s) => s.id === params.snapshot) ?? completed[0]
  if (!snapshot) {
    return (
      <div className="flex h-full flex-col items-center justify-center gap-3 px-6 text-center">
        <Network className="size-6 text-muted-foreground" aria-hidden="true" />
        <p className="font-medium">No completed analysis yet</p>
        <p className="max-w-sm text-muted-foreground">The explorer shows the code graph of a completed analysis.</p>
        <Button asChild size="sm" variant="outline">
          <Link to={`/p/${projectId}/history`}>Go to Analysis History</Link>
        </Button>
      </div>
    )
  }
  return (
    <ReactFlowProvider>
      <Explorer key={snapshot.id} snapshot={snapshot} snapshots={completed} />
    </ReactFlowProvider>
  )
}

function Explorer({ snapshot, snapshots }: { snapshot: SnapshotView; snapshots: SnapshotView[] }) {
  const snapshotId = snapshot.id
  const [params, update] = useExplorerParams()
  const store = useExplorerStore()
  const queryClient = useQueryClient()
  const [searchOpen, setSearchOpen] = useState(false)
  const [fitSignal, setFitSignal] = useState(0)
  const [focusId, setFocusId] = useState<number | null>(null)
  const [laidOut, setLaidOut] = useState<{ source: GraphView; dir: LayoutDirection; layout: Layout } | null>(null)
  const [layoutError, setLayoutError] = useState<string | null>(null)

  useEffect(() => store.open(snapshotId), [snapshotId, store])
  const ready = store.snapshotId === snapshotId

  const request = useMemo(
    () => ({
      expanded: [...store.expanded].sort((a, b) => a - b),
      edgeKinds: [...params.edges].sort(),
      includeTests: params.tests,
      includeExternal: params.libs,
    }),
    [store.expanded, params.edges, params.tests, params.libs],
  )
  const view = useGraphView(ready ? snapshotId : undefined, request)

  // First visit: open the modules so the default level is packages (spec §9), then stop.
  useEffect(() => {
    if (!ready || store.initialized || !view.data || view.isPlaceholderData) return
    const closedModules = view.data.nodes.filter((n) => n.kind === 'MODULE' && !n.expanded && n.childCount > 0).map((n) => n.id)
    if (closedModules.length > 0) store.expand(closedModules)
    else store.markInitialized()
  }, [ready, store, view.data, view.isPlaceholderData])

  // Layout runs off the main thread; state changes only when it finishes.
  useEffect(() => {
    if (!view.data) return
    let cancelled = false
    const source = view.data
    const dir = params.dir
    computeLayout(source, dir)
      .then((layout) => {
        if (!cancelled) {
          setLaidOut({ source, dir, layout })
          setLayoutError(null)
        }
      })
      .catch((e: unknown) => {
        if (!cancelled) setLayoutError(e instanceof Error ? e.message : 'Layout failed')
      })
    return () => {
      cancelled = true
    }
  }, [view.data, params.dir])
  const layout = laidOut?.layout ?? null
  const layouting = !!view.data && (laidOut?.source !== view.data || laidOut?.dir !== params.dir)

  // ⌘K / Ctrl+K opens symbol search.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setSearchOpen(true)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  const select = useCallback((id: number | null) => update({ node: id }), [update])

  // Keep the user oriented: refit while the default expansion settles and when filters or direction
  // change; after expanding/collapsing, centre the node that was toggled.
  const filterKey = `${params.dir}|${request.edgeKinds.join(',')}|${params.tests}|${params.libs}`
  const autoFitKey = store.initialized ? filterKey : `init|${layout?.nodes.length ?? 0}`

  // Expanding or collapsing a node also selects it: that is where the user's attention is.
  const toggle = useCallback(
    (id: number) => {
      store.toggle(id)
      update({ node: id })
      setFocusId(id)
    },
    [store, update],
  )

  /** Expands every ancestor of a node, selects it and centres it once laid out. */
  const reveal = useCallback(
    async (nodeId: number) => {
      const detail = await queryClient.fetchQuery({
        queryKey: ['graph', snapshotId, 'node', nodeId],
        queryFn: () => fetchNodeDetail(snapshotId, nodeId),
        staleTime: Infinity,
      })
      store.expand(detail.ancestors.map((a) => a.id))
      update({ node: nodeId })
      setFocusId(nodeId)
    },
    [queryClient, snapshotId, store, update],
  )

  const onPick = useCallback((node: NodeSummary) => void reveal(node.id), [reveal])
  const viewNode = view.data?.nodes.find((n) => n.id === params.node)

  return (
    <div className="flex h-full min-h-0 flex-col">
      <Toolbar
        params={params}
        onChange={update}
        snapshots={snapshots}
        snapshotId={snapshotId}
        view={view.data}
        layouting={layouting || view.isFetching}
        onSearch={() => setSearchOpen(true)}
        onFit={() => setFitSignal((n) => n + 1)}
        onReset={() => {
          store.reset()
          update({ node: null })
          setFitSignal((n) => n + 1)
        }}
      />
      <div className="grid min-h-0 flex-1 grid-cols-[1fr_400px]">
        <div className="relative min-h-0">
          {view.isError && <ErrorState title="Couldn't load the graph" message={view.error.message} onRetry={() => view.refetch()} />}
          {layoutError && <ErrorState title="Couldn't lay out the graph" message={layoutError} />}
          {!layout && !view.isError && (
            <div className="grid h-full place-items-center">
              <Spinner label="Loading graph" />
            </div>
          )}
          {layout && (
            <ExplorerCanvas
              layout={layout}
              direction={params.dir}
              selectedId={params.node}
              onSelect={select}
              onToggle={toggle}
              fitSignal={fitSignal}
              autoFitKey={layouting ? null : autoFitKey}
              focusId={focusId}
            />
          )}
        </div>
        <aside className="min-h-0 border-l bg-card/30" aria-label="Inspector">
          <Inspector
            snapshotId={snapshotId}
            selectedId={params.node}
            viewNode={viewNode}
            view={view.data}
            expanded={params.node !== null && store.expanded.includes(params.node)}
            onReveal={(id) => void reveal(id)}
            onToggle={toggle}
            onOpenSearch={() => setSearchOpen(true)}
          />
        </aside>
      </div>
      <SearchDialog snapshotId={snapshotId} open={searchOpen} onOpenChange={setSearchOpen} onPick={onPick} />
    </div>
  )
}
