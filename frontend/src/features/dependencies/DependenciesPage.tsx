import { FileCode2, RefreshCw, Waypoints } from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { SnapshotView } from '@/api/analyses'
import {
  useDependencies,
  useDependencyEvidence,
  type DependencyCell,
  type DependencyLevel,
  type DependencyView,
} from '@/api/architecture'
import { SnapshotGate } from '@/components/SnapshotGate'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Checkbox } from '@/components/ui/checkbox'
import { Label } from '@/components/ui/label'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { edgeKindLabel } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { DependencyMatrix } from './DependencyMatrix'
import { shortLabels } from './labels'

/** Dependencies: design structure matrix, cycles and coupling metrics at module, package or type level. */
export function DependenciesPage() {
  return (
    <SnapshotGate icon={Waypoints} emptyText="The dependency views are computed from the code graph of a completed analysis.">
      {(snapshot) => <Dependencies key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

const LEVELS: { value: DependencyLevel; label: string }[] = [
  { value: 'MODULE', label: 'Modules' },
  { value: 'PACKAGE', label: 'Packages' },
  { value: 'TYPE', label: 'Types' },
]

function Dependencies({ snapshot }: { snapshot: SnapshotView }) {
  const [search, setSearch] = useSearchParams()
  const level = (LEVELS.find((l) => l.value === search.get('level'))?.value ?? 'PACKAGE') as DependencyLevel
  const scope: number | 'all' | null = search.get('scope') === 'all' ? 'all' : Number(search.get('scope')) || null
  const tests = search.get('tests') === '1'
  const update = (patch: Record<string, string | null>) =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      for (const [k, v] of Object.entries(patch)) {
        if (v === null) next.delete(k)
        else next.set(k, v)
      }
      return next
    })

  // Package units double as the scope choices for the type level.
  const packages = useDependencies(snapshot.id, 'PACKAGE', null, tests)
  const deps = useDependencies(snapshot.id, level, level === 'TYPE' ? scope : null, tests)
  const [cell, setCell] = useState<{ source: number; target: number } | null>(null)
  const [highlightCycle, setHighlightCycle] = useState<number | null>(null)
  const [tab, setTab] = useState('cycles')

  const view = level === 'PACKAGE' ? packages.data : deps.data
  const needsScope = level === 'TYPE' && scope === null

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className="flex flex-wrap items-center gap-3 border-b px-4 py-2.5">
        <div role="radiogroup" aria-label="Level" className="inline-flex rounded-md border p-0.5 text-[12.5px]">
          {LEVELS.map((l) => (
            <button
              key={l.value}
              type="button"
              role="radio"
              aria-checked={level === l.value}
              onClick={() => {
                setCell(null)
                setHighlightCycle(null)
                update({ level: l.value === 'PACKAGE' ? null : l.value })
              }}
              className={cn(
                'rounded px-2.5 py-0.5',
                level === l.value ? 'bg-accent text-foreground' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {l.label}
            </button>
          ))}
        </div>
        {level === 'TYPE' && (
          <label className="flex items-center gap-2 text-[12.5px]">
            <span className="text-muted-foreground">in</span>
            <select
              value={scope ?? ''}
              onChange={(e) => {
                setCell(null)
                update({ scope: e.target.value || null })
              }}
              className="h-7 max-w-80 rounded-md border bg-background px-2 text-[12.5px]"
              aria-label="Package"
            >
              <option value="">Choose a package…</option>
              <option value="all">All packages</option>
              {packages.data?.units.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.qualifiedName ?? u.name} ({u.types})
                </option>
              ))}
            </select>
          </label>
        )}
        <div className="flex items-center gap-2">
          <Checkbox id="dep-tests" checked={tests} onCheckedChange={(v) => update({ tests: v ? '1' : null })} />
          <Label htmlFor="dep-tests" className="text-[12.5px] font-normal">
            Test code
          </Label>
        </div>
        {view && (
          <span className="ml-auto text-xs text-muted-foreground tabular-nums">
            {view.units.length} {LEVELS.find((l) => l.value === level)!.label.toLowerCase()} · {view.cells.length} dependencies ·{' '}
            {view.cycles.length} {view.cycles.length === 1 ? 'cycle' : 'cycles'}
          </span>
        )}
      </div>

      {needsScope ? (
        <div className="grid flex-1 place-items-center px-6 text-center text-muted-foreground">
          Choose a package (or all packages) to see the dependencies between types.
        </div>
      ) : (level === 'PACKAGE' ? packages : deps).isPending ? (
        <div className="grid flex-1 place-items-center">
          <Spinner />
        </div>
      ) : (level === 'PACKAGE' ? packages : deps).isError ? (
        <ErrorState
          message={(level === 'PACKAGE' ? packages : deps).error!.message}
          onRetry={() => (level === 'PACKAGE' ? packages : deps).refetch()}
        />
      ) : view ? (
        <Loaded
          snapshotId={snapshot.id}
          view={view}
          tests={tests}
          cell={cell}
          onCell={(c) => {
            setCell({ source: c.source, target: c.target })
            setTab('evidence')
          }}
          highlightCycle={highlightCycle}
          onHighlightCycle={setHighlightCycle}
          tab={tab}
          onTab={setTab}
          refreshing={(level === 'PACKAGE' ? packages : deps).isFetching}
        />
      ) : null}
    </div>
  )
}

interface LoadedProps {
  snapshotId: string
  view: DependencyView
  tests: boolean
  cell: { source: number; target: number } | null
  onCell: (cell: DependencyCell) => void
  highlightCycle: number | null
  onHighlightCycle: (index: number | null) => void
  tab: string
  onTab: (tab: string) => void
  refreshing: boolean
}

function Loaded({ snapshotId, view, tests, cell, onCell, highlightCycle, onHighlightCycle, tab, onTab, refreshing }: LoadedProps) {
  const { labels, prefix } = useMemo(() => shortLabels(view.units), [view.units])
  const highlighted = useMemo(() => {
    const ids = new Set<number>()
    if (highlightCycle !== null) view.cycles[highlightCycle]?.members.forEach((m) => ids.add(m))
    if (cell) {
      ids.add(cell.source)
      ids.add(cell.target)
    }
    return ids
  }, [view.cycles, highlightCycle, cell])

  if (view.units.length === 0) {
    return <div className="grid flex-1 place-items-center text-muted-foreground">Nothing to show at this level.</div>
  }

  return (
    <div className="flex min-h-0 flex-1">
      <div className="min-w-0 flex-1 overflow-auto p-4">
        <p className="mb-3 text-xs text-muted-foreground">
          Row depends on column{prefix && <> · packages under <span className="font-mono">{prefix}</span></>}. Units are
          ordered dependencies-first, so marks above the diagonal come from cycles (red).
          {refreshing && <RefreshCw className="ml-2 inline size-3 animate-spin" aria-label="Updating" />}
        </p>
        <DependencyMatrix
          units={view.units}
          cells={view.cells}
          labels={labels}
          selected={cell}
          highlighted={highlighted}
          onSelect={onCell}
        />
      </div>
      <aside aria-label="Dependency details" className="flex w-[400px] shrink-0 flex-col border-l">
        <Tabs value={tab} onValueChange={onTab} className="flex min-h-0 flex-1 flex-col gap-0">
          <TabsList className="m-3 mb-0">
            <TabsTrigger value="cycles">Cycles ({view.cycles.length})</TabsTrigger>
            <TabsTrigger value="metrics">Metrics</TabsTrigger>
            <TabsTrigger value="evidence" disabled={!cell}>
              Evidence
            </TabsTrigger>
          </TabsList>
          <TabsContent value="cycles" className="min-h-0 flex-1 overflow-y-auto p-3">
            <Cycles view={view} labels={labels} highlight={highlightCycle} onHighlight={onHighlightCycle} onCell={onCell} />
          </TabsContent>
          <TabsContent value="metrics" className="min-h-0 flex-1 overflow-y-auto p-3">
            <Metrics view={view} labels={labels} />
          </TabsContent>
          <TabsContent value="evidence" className="min-h-0 flex-1 overflow-y-auto p-3">
            {cell && <Evidence snapshotId={snapshotId} cell={cell} labels={labels} tests={tests} view={view} />}
          </TabsContent>
        </Tabs>
      </aside>
    </div>
  )
}

function Cycles({
  view,
  labels,
  highlight,
  onHighlight,
  onCell,
}: {
  view: DependencyView
  labels: Map<number, string>
  highlight: number | null
  onHighlight: (i: number | null) => void
  onCell: (c: DependencyCell) => void
}) {
  if (view.cycles.length === 0) {
    return <p className="text-[13px] text-muted-foreground">No circular dependencies at this level.</p>
  }
  return (
    <ul className="flex flex-col gap-2 text-[13px]">
      {view.cycles.map((c, i) => (
        <li key={i}>
          <div
            className={cn('rounded-md border p-2.5', highlight === i && 'border-rose-500/60 bg-rose-500/5')}
            onMouseEnter={() => onHighlight(i)}
            onMouseLeave={() => onHighlight(null)}
          >
            <p className="mb-1.5 text-xs text-muted-foreground">
              {c.members.length} units depend on each other. Example cycle:
            </p>
            <p className="flex flex-wrap items-center gap-1 font-mono text-xs">
              {c.path.map((id, k) => {
                const next = c.path[k + 1]
                const step = next === undefined ? undefined : view.cells.find((x) => x.source === id && x.target === next)
                return (
                  <span key={k} className="inline-flex items-center gap-1">
                    <span>{labels.get(id)}</span>
                    {step && (
                      <button
                        type="button"
                        className="rounded px-1 text-muted-foreground hover:bg-accent hover:text-foreground"
                        onClick={() => onCell(step)}
                        aria-label={`Show why ${labels.get(id)} depends on ${labels.get(next!)}`}
                        title={`${step.relationships} relationships — show evidence`}
                      >
                        →
                      </button>
                    )}
                  </span>
                )
              })}
            </p>
          </div>
        </li>
      ))}
    </ul>
  )
}

type SortKey = 'distance' | 'instability' | 'afferent' | 'efferent'

function Metrics({ view, labels }: { view: DependencyView; labels: Map<number, string> }) {
  const [sort, setSort] = useState<SortKey>('distance')
  const rows = useMemo(() => [...view.units].sort((a, b) => (b[sort] ?? -1) - (a[sort] ?? -1)), [view.units, sort])
  const header = (key: SortKey, label: string, title: string) => (
    <th scope="col" className="px-1.5 py-1 text-right font-medium" aria-sort={sort === key ? 'descending' : 'none'}>
      <button type="button" title={title} onClick={() => setSort(key)} className={cn('hover:text-foreground', sort === key && 'text-foreground')}>
        {label}
      </button>
    </th>
  )
  return (
    <div className="flex flex-col gap-2">
      <table className="w-full text-[12px] tabular-nums">
        <thead className="text-muted-foreground">
          <tr>
            <th scope="col" className="px-1.5 py-1 text-left font-medium">
              Unit
            </th>
            {header('afferent', 'Ca', 'Afferent coupling: units that depend on this one')}
            {header('efferent', 'Ce', 'Efferent coupling: units this one depends on')}
            {header('instability', 'I', 'Instability: Ce / (Ca + Ce)')}
            <th scope="col" className="px-1.5 py-1 text-right font-medium" title="Abstractness: abstract types / types">
              A
            </th>
            {header('distance', 'D', 'Distance from the main sequence: |A + I − 1|')}
          </tr>
        </thead>
        <tbody>
          {rows.map((u) => (
            <tr key={u.id} className="border-t">
              <td className="max-w-40 truncate px-1.5 py-1" title={u.qualifiedName ?? u.name}>
                {labels.get(u.id)}
              </td>
              <td className="px-1.5 py-1 text-right">{u.afferent}</td>
              <td className="px-1.5 py-1 text-right">{u.efferent}</td>
              <td className="px-1.5 py-1 text-right" title={u.instability === null ? 'Isolated: no dependencies either way' : undefined}>
                {u.instability === null ? '–' : u.instability.toFixed(2)}
              </td>
              <td className="px-1.5 py-1 text-right">{u.abstractness.toFixed(2)}</td>
              <td
                className={cn(
                  'px-1.5 py-1 text-right',
                  u.distance !== null && u.distance >= 0.7 && 'font-medium text-amber-600 dark:text-amber-400',
                )}
              >
                {u.distance === null ? '–' : u.distance.toFixed(2)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <p className="text-[11px] text-muted-foreground">
        Robert C. Martin's package metrics. High D means a unit is either concrete and heavily depended on (hard to
        change) or abstract and unused. Isolated units (–) have no instability. Metrics describe structure; they are
        not a verdict.
      </p>
    </div>
  )
}

function Evidence({
  snapshotId,
  cell,
  labels,
  tests,
  view,
}: {
  snapshotId: string
  cell: { source: number; target: number }
  labels: Map<number, string>
  tests: boolean
  view: DependencyView
}) {
  const { projectId } = useParams()
  const evidence = useDependencyEvidence(snapshotId, cell, tests)
  const summary = view.cells.find((c) => c.source === cell.source && c.target === cell.target)
  const items = evidence.data?.pages.flatMap((p) => p.items) ?? []
  const total = evidence.data?.pages[0]?.total ?? 0

  return (
    <div className="flex flex-col gap-3 text-[13px]">
      <div>
        <p className="font-medium">
          {labels.get(cell.source)} → {labels.get(cell.target)}
        </p>
        {summary && (
          <p className="text-xs text-muted-foreground">
            {Object.entries(summary.kinds)
              .map(([k, n]) => `${n} ${edgeKindLabel(k).toLowerCase()}`)
              .join(' · ')}
            {summary.inCycle && <span className="text-rose-600 dark:text-rose-400"> · part of a cycle</span>}
          </p>
        )}
      </div>
      {evidence.isPending ? (
        <Spinner />
      ) : evidence.isError ? (
        <ErrorState message={evidence.error.message} onRetry={() => evidence.refetch()} />
      ) : (
        <>
          <ul className="flex flex-col gap-1.5" aria-label="Relationships">
            {items.map((r, i) => (
              <li key={i} className="rounded-md border px-2.5 py-2">
                <div className="flex items-center gap-1.5 font-mono text-xs">
                  <Link
                    to={`/p/${projectId}/explorer?snapshot=${snapshotId}&node=${r.from.id}`}
                    className="truncate hover:underline"
                    title={r.from.qualifiedName ?? r.from.name}
                  >
                    {r.from.name}
                  </Link>
                  <span className="shrink-0 text-muted-foreground">→</span>
                  <Link
                    to={`/p/${projectId}/explorer?snapshot=${snapshotId}&node=${r.to.id}`}
                    className="truncate hover:underline"
                    title={r.to.qualifiedName ?? r.to.name}
                  >
                    {r.to.name}
                  </Link>
                  <span className="ml-auto shrink-0 font-sans text-[10.5px] text-muted-foreground">
                    {edgeKindLabel(r.kind)}
                    {r.resolution === 'INFERRED' ? ' · inferred' : ''}
                  </span>
                </div>
                {r.evidence.length > 0 && (
                  <p className="mt-1 flex flex-wrap gap-x-2 text-[11px] text-muted-foreground">
                    {r.evidence.slice(0, 3).map((ev, k) => (
                      <span key={k} className="inline-flex items-center gap-1 font-mono">
                        <FileCode2 className="size-3" aria-hidden="true" />
                        {ev.path.split('/').pop()}:{ev.line}
                      </span>
                    ))}
                    {r.occurrences > 3 && <span>+{r.occurrences - 3} more</span>}
                  </p>
                )}
              </li>
            ))}
          </ul>
          {evidence.hasNextPage && (
            <button
              type="button"
              className="text-xs text-muted-foreground underline underline-offset-2 hover:text-foreground"
              onClick={() => evidence.fetchNextPage()}
              disabled={evidence.isFetchingNextPage}
            >
              Show more ({items.length} of {total})
            </button>
          )}
        </>
      )}
    </div>
  )
}
