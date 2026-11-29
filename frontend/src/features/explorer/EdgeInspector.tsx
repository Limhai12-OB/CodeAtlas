import { ArrowLeftRight, ArrowRight, FileCode2 } from 'lucide-react'
import { useState } from 'react'
import { useDependencyEvidence } from '@/api/architecture'
import type { GraphView, ViewEdge, ViewNode } from '@/api/graph'
import { SourcePreview } from '@/components/SourcePreview'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { edgeKindLabel } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { describeKinds } from './canvas/edges'
import { KindBadge } from './canvas/KindBadge'
import type { EdgeRef } from './state'

interface Props {
  snapshotId: string
  edgeRef: EdgeRef
  view: GraphView | undefined
  includeTests: boolean
  onSelectNode: (id: number) => void
  onSelectEdge: (edge: EdgeRef) => void
}

/**
 * A relationship line: what it is made of (calls, references, …) and every place in the code behind it,
 * each opening the source at that line.
 */
export function EdgeInspector({ snapshotId, edgeRef, view, includeTests, onSelectNode, onSelectEdge }: Props) {
  const edge = view?.edges.find((e) => e.source === edgeRef.source && e.target === edgeRef.target)
  const source = view?.nodes.find((n) => n.id === edgeRef.source)
  const target = view?.nodes.find((n) => n.id === edgeRef.target)
  const reverse = view?.edges.find((e) => e.source === edgeRef.target && e.target === edgeRef.source)

  if (!edge || !source || !target) {
    return (
      <div className="p-4 text-[13px] text-muted-foreground">
        This relationship is not on the canvas any more (a box was opened or closed, or a filter changed).
      </div>
    )
  }
  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex flex-col gap-2 border-b px-4 py-3">
        <p className="text-[11px] font-medium tracking-wide text-muted-foreground uppercase">Relationship</p>
        <div className="flex flex-wrap items-center gap-1.5">
          <NodeChip node={source} onClick={() => onSelectNode(source.id)} />
          <ArrowRight className="size-4 shrink-0 text-primary" aria-label="depends on" />
          <NodeChip node={target} onClick={() => onSelectNode(target.id)} />
        </div>
        <p className="text-[13px]">
          <span className="font-medium">{source.name}</span> depends on <span className="font-medium">{target.name}</span>:{' '}
          {describeKinds(edge.kinds)}.
        </p>
        <Resolution edge={edge} />
        {reverse && (
          <button
            type="button"
            onClick={() => onSelectEdge({ source: reverse.source, target: reverse.target })}
            className="inline-flex w-fit items-center gap-1.5 text-xs text-amber-700 underline-offset-2 hover:underline dark:text-amber-400"
          >
            <ArrowLeftRight className="size-3.5" aria-hidden="true" />
            {target.name} also depends on {source.name} ({reverse.relationships}): a mutual dependency
          </button>
        )}
      </header>
      <div className="min-h-0 flex-1 overflow-y-auto px-4 py-3">
        {edge.source < 0 || edge.target < 0 ? (
          <p className="text-[13px] text-muted-foreground">
            Library groups are summaries of many library types, so their individual references are not listed here. Select the
            other box to see its relationships one by one.
          </p>
        ) : (
          <Evidence snapshotId={snapshotId} edge={edge} includeTests={includeTests} />
        )}
      </div>
    </div>
  )
}

function NodeChip({ node, onClick }: { node: ViewNode; onClick: () => void }) {
  return (
    <button
      type="button"
      onClick={onClick}
      title={`Select ${node.qualifiedName ?? node.name}`}
      aria-label={`Select ${node.name}`}
      className="inline-flex min-w-0 items-center gap-1.5 rounded-md border px-1.5 py-0.5 hover:bg-accent"
    >
      <KindBadge kind={node.kind} />
      <span className="truncate font-mono text-[12px]">{node.name}</span>
    </button>
  )
}

function Resolution({ edge }: { edge: ViewEdge }) {
  const total = edge.resolved + edge.inferred + edge.external
  if (total === 0) return null
  const parts: [string, number, string][] = [
    ['resolved', edge.resolved, 'bg-primary'],
    ['inferred', edge.inferred, 'bg-primary/40'],
    ['to libraries', edge.external, 'bg-muted-foreground/40'],
  ]
  return (
    <div className="flex flex-col gap-1">
      <div className="flex h-1.5 overflow-hidden rounded-full bg-muted" aria-hidden="true">
        {parts.map(([label, n, color]) => n > 0 && <div key={label} className={color} style={{ width: `${(100 * n) / total}%` }} />)}
      </div>
      <p className="text-[11px] text-muted-foreground">
        {parts
          .filter(([, n]) => n > 0)
          .map(([label, n]) => `${n} ${label}`)
          .join(' · ')}{' '}
        · {edge.occurrences} place{edge.occurrences === 1 ? '' : 's'} in the code
      </p>
    </div>
  )
}

function Evidence({ snapshotId, edge, includeTests }: { snapshotId: string; edge: ViewEdge; includeTests: boolean }) {
  const evidence = useDependencyEvidence(snapshotId, { source: edge.source, target: edge.target }, includeTests)
  const [open, setOpen] = useState<string | null>(null)
  if (evidence.isPending) return <Spinner />
  if (evidence.isError) return <ErrorState message={evidence.error.message} onRetry={() => evidence.refetch()} />
  // The canvas shows only the selected relationship kinds; list the same ones.
  const visible = new Set(Object.keys(edge.kinds))
  const items = evidence.data.pages.flatMap((p) => p.items).filter((r) => visible.has(r.kind))
  const total = evidence.data.pages[0]?.total ?? 0

  return (
    <div className="flex flex-col gap-2 text-[13px]">
      <h3 className="text-xs font-medium text-muted-foreground">Where in the code</h3>
      <ul className="flex flex-col gap-1.5" aria-label="Relationships behind this line">
        {items.map((r, i) => (
          <li key={i} className="rounded-md border">
            <div className="flex items-center gap-1.5 px-2.5 pt-2 font-mono text-[12px]">
              <span className="truncate" title={r.from.qualifiedName ?? r.from.name}>
                {r.from.name}
              </span>
              <span className="shrink-0 text-muted-foreground">→</span>
              <span className="truncate" title={r.to.qualifiedName ?? r.to.name}>
                {r.to.name}
              </span>
              <span className="ml-auto shrink-0 font-sans text-[10.5px] text-muted-foreground">
                {edgeKindLabel(r.kind)}
                {r.resolution === 'INFERRED' ? ' · inferred' : ''}
              </span>
            </div>
            <div className="flex flex-wrap gap-1 px-2 pt-1 pb-2">
              {r.evidence.map((ev) => {
                const key = `${i}:${ev.path}:${ev.line}`
                return (
                  <button
                    key={key}
                    type="button"
                    aria-pressed={open === key}
                    onClick={() => setOpen(open === key ? null : key)}
                    className={cn(
                      'inline-flex items-center gap-1 rounded px-1.5 py-0.5 font-mono text-[11px] text-muted-foreground hover:bg-accent hover:text-foreground',
                      open === key && 'bg-accent text-foreground',
                    )}
                  >
                    <FileCode2 className="size-3" aria-hidden="true" />
                    {ev.path.split('/').pop()}:{ev.line}
                  </button>
                )
              })}
              {r.occurrences > r.evidence.length && (
                <span className="self-center text-[11px] text-muted-foreground">+{r.occurrences - r.evidence.length} more</span>
              )}
            </div>
            {r.evidence.map((ev) =>
              open === `${i}:${ev.path}:${ev.line}` ? (
                <div key={ev.path + ev.line} className="px-2 pb-2">
                  <SourcePreview snapshotId={snapshotId} path={ev.path} line={ev.line} />
                </div>
              ) : null,
            )}
          </li>
        ))}
      </ul>
      {items.length === 0 && <p className="text-muted-foreground">No individual relationships to list.</p>}
      {evidence.hasNextPage && (
        <button
          type="button"
          className="text-xs text-muted-foreground underline underline-offset-2 hover:text-foreground"
          disabled={evidence.isFetchingNextPage}
          onClick={() => evidence.fetchNextPage()}
        >
          Show more ({evidence.data.pages.flatMap((p) => p.items).length} of {total})
        </button>
      )}
    </div>
  )
}
