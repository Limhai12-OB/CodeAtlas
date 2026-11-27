import { ArrowDownLeft, ArrowUpRight, Bot, ChevronRight, FileCode2, Minus, MousePointerClick, Plus, Search } from 'lucide-react'
import { Link, useParams } from 'react-router'
import { useState } from 'react'
import { useFileContent, useNodeDetail, useRelations, type Direction, type GraphView, type ViewNode } from '@/api/graph'
import { CodeView } from '@/components/CodeView'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { formatCount } from '@/lib/format'
import { cn } from '@/lib/utils'
import { KindBadge } from './canvas/KindBadge'
import { kindLabel } from './canvas/kinds'
import { Parameters } from '@/components/Parameters'
import { EDGE_KIND_LABELS, LAYERS, roleLabel } from '@/lib/architecture'

const RESOLUTION_LABEL: Record<string, { label: string; className: string }> = {
  RESOLVED: { label: 'Resolved', className: 'text-primary' },
  INFERRED: { label: 'Inferred', className: 'text-primary/70' },
  EXTERNAL: { label: 'Library', className: 'text-muted-foreground' },
}

const KIND_LABEL = EDGE_KIND_LABELS

interface SourceTarget {
  path: string
  line?: number
  range?: [number, number]
}

interface Props {
  snapshotId: string
  selectedId: number | null
  /** The selected node as currently shown on the canvas (absent when it is collapsed away). */
  viewNode: ViewNode | undefined
  /** Current projection, for the selection's rolled-up connections on the canvas. */
  view: GraphView | undefined
  expanded: boolean
  onReveal: (nodeId: number) => void
  onToggle: (nodeId: number) => void
  onOpenSearch: () => void
}

export function Inspector(props: Props) {
  if (props.selectedId === null) return <EmptyInspector onOpenSearch={props.onOpenSearch} />
  if (props.selectedId < 0) {
    return props.viewNode ? <LibraryInspector node={props.viewNode} /> : <EmptyInspector onOpenSearch={props.onOpenSearch} />
  }
  return <NodeInspector key={props.selectedId} {...props} selectedId={props.selectedId} />
}

function EmptyInspector({ onOpenSearch }: { onOpenSearch: () => void }) {
  return (
    <div className="flex h-full flex-col items-center justify-center gap-4 px-8 text-center">
      <MousePointerClick className="size-5 text-muted-foreground" aria-hidden="true" />
      <div>
        <p className="font-medium">Select a node</p>
        <p className="mt-1 text-[13px] text-muted-foreground">
          Click a package, type or member to see its details, relationships and source. Double-click (or use the chevron) to
          expand it.
        </p>
      </div>
      <Button variant="outline" size="sm" onClick={onOpenSearch}>
        <Search /> Find a symbol <kbd className="ml-1 font-mono text-[10px] text-muted-foreground">⌘K</kbd>
      </Button>
    </div>
  )
}

function LibraryInspector({ node }: { node: ViewNode }) {
  return (
    <div className="flex flex-col gap-3 p-4">
      <div className="flex items-center gap-2">
        <KindBadge kind="LIBRARY" />
        <h2 className="font-mono text-sm font-medium">{node.name}</h2>
      </div>
      <p className="text-[13px] text-muted-foreground">
        {node.childCount} library type{node.childCount === 1 ? '' : 's'} from this package family are used by the code
        shown. Library code is not analysed; relationships to it come from imports and declared types.
      </p>
    </div>
  )
}

function NodeInspector({ snapshotId, selectedId, viewNode, view, expanded, onReveal, onToggle }: Props & { selectedId: number }) {
  const { projectId } = useParams()
  const detail = useNodeDetail(snapshotId, selectedId)
  const [tab, setTab] = useState('overview')
  const [source, setSource] = useState<SourceTarget | null>(null)

  const openSource = (target: SourceTarget) => {
    setSource(target)
    setTab('source')
  }

  if (detail.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (detail.isError) return <ErrorState message={detail.error.message} onRetry={() => detail.refetch()} />

  const d = detail.data
  const location = d.node.location
  const nodeSource: SourceTarget | null = location
    ? { path: location.path, line: location.startLine ?? undefined, range: rangeOf(location.startLine, location.endLine) }
    : null

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex flex-col gap-2 border-b px-4 py-3">
        {d.ancestors.length > 0 && (
          <nav aria-label="Breadcrumb" className="flex flex-wrap items-center gap-0.5 text-[11px] text-muted-foreground">
            {d.ancestors.map((a, i) => (
              <span key={a.id} className="flex items-center gap-0.5">
                {i > 0 && <ChevronRight className="size-3" aria-hidden="true" />}
                <button type="button" className="hover:text-foreground hover:underline" onClick={() => onReveal(a.id)}>
                  {a.name}
                </button>
              </span>
            ))}
          </nav>
        )}
        <div className="flex items-start gap-2">
          <KindBadge kind={d.node.kind} className="mt-0.5" />
          <div className="min-w-0 flex-1">
            <h2 className="truncate font-semibold" title={d.node.name}>
              {d.node.name}
            </h2>
            <p className="truncate font-mono text-[11px] text-muted-foreground" title={d.node.qualifiedName ?? ''}>
              {kindLabel(d.node.kind)}
              {d.node.qualifiedName && d.node.qualifiedName !== d.node.name ? ` · ${d.node.qualifiedName}` : ''}
            </p>
          </div>
          {(viewNode?.childCount ?? d.node.childCount) > 0 && (
            <Button size="sm" variant="outline" className="h-7 shrink-0 px-2" onClick={() => onToggle(selectedId)}>
              {expanded ? <Minus /> : <Plus />} {expanded ? 'Collapse' : 'Expand'}
            </Button>
          )}
        </div>
        <Link
          to={`/p/${projectId}/assistant?snapshot=${snapshotId}&node=${selectedId}`}
          className="inline-flex w-fit items-center gap-1 text-xs text-muted-foreground underline-offset-2 hover:text-foreground hover:underline"
        >
          <Bot className="size-3.5" aria-hidden="true" /> Ask the assistant about {d.node.name}
        </Link>
      </header>

      <Tabs value={tab} onValueChange={setTab} className="flex min-h-0 flex-1 flex-col gap-0">
        <TabsList className="mx-4 mt-3 w-auto">
          <TabsTrigger value="overview">Overview</TabsTrigger>
          <TabsTrigger value="relations">Relationships</TabsTrigger>
          <TabsTrigger value="source" disabled={!nodeSource && !source}>
            Source
          </TabsTrigger>
        </TabsList>

        <TabsContent value="overview" className="min-h-0 overflow-auto px-4 py-3">
          <Overview
            detail={d}
            childCount={viewNode?.childCount}
            onOpenSource={nodeSource ? () => openSource(nodeSource) : undefined}
          />
          {view && <ViewConnections nodeId={selectedId} view={view} onReveal={onReveal} />}
        </TabsContent>
        <TabsContent value="relations" className="min-h-0 overflow-auto px-4 py-3">
          <Relations
            snapshotId={snapshotId}
            nodeId={selectedId}
            outgoing={d.outgoing}
            incoming={d.incoming}
            onReveal={onReveal}
            onOpenSource={openSource}
          />
        </TabsContent>
        <TabsContent value="source" className="min-h-0 overflow-auto px-4 py-3">
          {(source ?? nodeSource) && <SourcePane snapshotId={snapshotId} target={(source ?? nodeSource)!} />}
        </TabsContent>
      </Tabs>
    </div>
  )
}

/** Javadoc inline tags ({@link Foo}, {@code bar}) shown as their plain text. */
function plainJavadoc(text: string): string {
  return text.replace(/\{@\w+\s+([^}]*)\}/g, (_, body: string) => body.split('#').pop()!.trim())
}

function rangeOf(start: number | null, end: number | null): [number, number] | undefined {
  return start !== null && end !== null ? [start, end] : undefined
}

function Overview({
  detail,
  childCount,
  onOpenSource,
}: {
  detail: NonNullable<ReturnType<typeof useNodeDetail>['data']>
  /** Children passing the current filters (the stored count includes hidden test code). */
  childCount?: number
  onOpenSource?: () => void
}) {
  const { node, annotations, modifiers, attributes, parameters, outgoing, incoming } = detail
  const facts: [string, string][] = []
  if (attributes.table) facts.push(['Table', `${attributes.table}${attributes.tableSource === '@Table' ? '' : ' (default naming)'}`])
  if (attributes.bean === 'true') facts.push(['Bean', '@Bean factory method'])
  if (attributes.signature) facts.push(['Signature', attributes.signature])
  if (attributes.fieldType) facts.push(['Type', attributes.fieldType])
  if (attributes.typeParameters) facts.push(['Type parameters', attributes.typeParameters])
  if (modifiers.length) facts.push(['Modifiers', modifiers.join(' ')])
  const contains = childCount ?? node.childCount
  if (contains) facts.push(['Contains', `${contains} item${contains === 1 ? '' : 's'}`])
  if (node.test) facts.push(['Scope', 'Test code'])
  const count = (list: { count: number }[]) => list.reduce((n, r) => n + r.count, 0)

  return (
    <div className="flex flex-col gap-5 text-[13px]">
      {node.role && (
        <p className="flex items-center gap-2">
          {node.layer && LAYERS[node.layer] && (
            <span className={cn('size-2 shrink-0 rounded-full', LAYERS[node.layer].dot)} aria-hidden="true" />
          )}
          <span className="font-medium">Spring {roleLabel(node.role).toLowerCase()}</span>
          {node.layer && LAYERS[node.layer] && (
            <span className="text-muted-foreground">· {LAYERS[node.layer].label.toLowerCase()} layer</span>
          )}
        </p>
      )}

      {attributes.javadoc && <p className="text-muted-foreground">{plainJavadoc(attributes.javadoc)}</p>}

      {annotations.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {annotations.map((a, i) => (
            <span
              key={`${a.qualifiedName}-${i}`}
              title={a.qualifiedName + (Object.keys(a.attributes).length ? ` ${JSON.stringify(a.attributes)}` : '')}
              className="rounded border bg-muted/40 px-1.5 py-0.5 font-mono text-[11px]"
            >
              @{a.name}
              {a.attributes.value && <span className="text-muted-foreground">({a.attributes.value})</span>}
            </span>
          ))}
        </div>
      )}

      {facts.length > 0 && (
        <dl className="grid grid-cols-[110px_1fr] gap-x-3 gap-y-1.5">
          {facts.map(([k, v]) => (
            <div key={k} className="contents">
              <dt className="text-muted-foreground">{k}</dt>
              <dd className="font-mono text-xs break-words">{v}</dd>
            </div>
          ))}
        </dl>
      )}

      {parameters.length > 0 && <Parameters parameters={parameters} />}

      {node.location && (
        <button
          type="button"
          onClick={onOpenSource}
          className="flex items-center gap-2 rounded-md border px-2.5 py-2 text-left hover:bg-accent/60"
        >
          <FileCode2 className="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
          <span className="truncate font-mono text-xs">
            {node.location.path}
            {node.location.startLine !== null && (
              <span className="text-muted-foreground">
                :{node.location.startLine}–{node.location.endLine}
              </span>
            )}
          </span>
        </button>
      )}

      {(count(outgoing) > 0 || count(incoming) > 0) && (
        <div className="grid grid-cols-2 gap-3">
          <RelationSummary icon="out" title="Depends on" total={count(outgoing)} kinds={outgoing} />
          <RelationSummary icon="in" title="Used by" total={count(incoming)} kinds={incoming} />
        </div>
      )}
    </div>
  )
}

/**
 * What the selection is connected to on the canvas right now, with everything it contains rolled up
 * (this is what makes packages and modules informative: their own relationships are their contents').
 */
function ViewConnections({ nodeId, view, onReveal }: { nodeId: number; view: GraphView; onReveal: (id: number) => void }) {
  const byId = new Map(view.nodes.map((n) => [n.id, n]))
  const out = view.edges.filter((e) => e.source === nodeId).sort((a, b) => b.relationships - a.relationships)
  const inc = view.edges.filter((e) => e.target === nodeId).sort((a, b) => b.relationships - a.relationships)
  if (out.length === 0 && inc.length === 0) return null

  const list = (title: string, edges: typeof out, other: (e: (typeof out)[number]) => number) =>
    edges.length > 0 && (
      <div>
        <p className="mb-1 text-[11px] text-muted-foreground">{title}</p>
        <ul className="flex flex-col gap-0.5">
          {edges.slice(0, 12).map((e) => {
            const n = byId.get(other(e))
            if (!n) return null
            return (
              <li key={`${e.source}-${e.target}`} className="flex items-center gap-1.5 text-[13px]">
                <KindBadge kind={n.kind} className="size-4 text-[10px]" />
                <button
                  type="button"
                  className="min-w-0 truncate text-left hover:underline disabled:no-underline"
                  title={n.qualifiedName ?? n.name}
                  disabled={n.id < 0}
                  onClick={() => onReveal(n.id)}
                >
                  {n.name}
                </button>
                <span
                  className="ml-auto shrink-0 font-mono text-[11px] text-muted-foreground tabular-nums"
                  title={Object.entries(e.kinds).map(([k, c]) => `${c} ${k.toLowerCase()}`).join(', ')}
                >
                  {e.relationships}
                </span>
              </li>
            )
          })}
          {edges.length > 12 && <li className="text-[11px] text-muted-foreground">and {edges.length - 12} more</li>}
        </ul>
      </div>
    )

  return (
    <section className="mt-5 flex flex-col gap-3 border-t pt-4" aria-label="Connections in this view">
      <h3 className="text-xs font-medium tracking-wide text-muted-foreground uppercase">Connections in this view</h3>
      {list('Depends on', out, (e) => e.target)}
      {list('Used by', inc, (e) => e.source)}
    </section>
  )
}

function RelationSummary({ icon, title, total, kinds }: { icon: 'in' | 'out'; title: string; total: number; kinds: { kind: string; count: number }[] }) {
  const Icon = icon === 'out' ? ArrowUpRight : ArrowDownLeft
  return (
    <div className="rounded-md border px-3 py-2">
      <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground">
        <Icon className="size-3.5" aria-hidden="true" /> {title}
      </div>
      <div className="mt-0.5 font-mono text-base font-medium tabular-nums">{formatCount(total)}</div>
      <ul className="mt-1 text-[11px] text-muted-foreground">
        {kinds.map((k) => (
          <li key={k.kind}>
            {k.count} {KIND_LABEL[k.kind]?.toLowerCase() ?? k.kind}
          </li>
        ))}
      </ul>
    </div>
  )
}

function Relations({
  snapshotId,
  nodeId,
  outgoing,
  incoming,
  onReveal,
  onOpenSource,
}: {
  snapshotId: string
  nodeId: number
  outgoing: { kind: string; count: number }[]
  incoming: { kind: string; count: number }[]
  onReveal: (id: number) => void
  onOpenSource: (target: SourceTarget) => void
}) {
  const [direction, setDirection] = useState<Direction>('out')
  const [kinds, setKinds] = useState<string[]>([])
  const relations = useRelations(snapshotId, nodeId, direction, kinds)
  const counts = direction === 'out' ? outgoing : incoming
  const items = relations.data?.pages.flatMap((p) => p.items) ?? []
  const total = relations.data?.pages[0]?.total ?? 0

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center gap-2">
        <div role="radiogroup" aria-label="Direction" className="inline-flex rounded-md border p-0.5 text-[12px]">
          {(['out', 'in'] as const).map((d) => (
            <button
              key={d}
              type="button"
              role="radio"
              aria-checked={direction === d}
              onClick={() => setDirection(d)}
              className={cn(
                'rounded px-2 py-0.5',
                direction === d ? 'bg-accent text-foreground' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {d === 'out' ? 'Depends on' : 'Used by'}
            </button>
          ))}
        </div>
        <span className="text-xs text-muted-foreground tabular-nums">{formatCount(total)}</span>
      </div>
      <div className="flex flex-wrap gap-1" aria-label="Relationship kinds">
        {[...counts].sort((a, b) => b.count - a.count).map(({ kind: k, count }) => {
          const active = kinds.includes(k)
          return (
            <button
              key={k}
              type="button"
              aria-pressed={active}
              onClick={() => setKinds(active ? kinds.filter((x) => x !== k) : [...kinds, k])}
              className={cn(
                'rounded-full border px-2 py-0.5 text-[11px]',
                active ? 'border-primary/60 bg-primary/10 text-foreground' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {KIND_LABEL[k] ?? k} {count}
            </button>
          )
        })}
      </div>

      {relations.isPending && <Spinner className="py-6" />}
      {relations.isError && <ErrorState message={relations.error.message} />}
      {!relations.isPending && items.length === 0 && (
        <p className="py-6 text-center text-[13px] text-muted-foreground">No relationships in this direction.</p>
      )}

      <ul className="flex flex-col divide-y rounded-md border">
        {items.map((r, i) => {
          const res = RESOLUTION_LABEL[r.resolution] ?? RESOLUTION_LABEL.RESOLVED!
          return (
            <li key={`${r.node.id}-${r.kind}-${i}`} className="flex flex-col gap-1 px-2.5 py-2">
              <div className="flex items-center gap-1.5">
                <KindBadge kind={r.node.kind} className="size-4 text-[10px]" />
                <button
                  type="button"
                  className="min-w-0 truncate text-left text-[13px] font-medium hover:underline disabled:no-underline"
                  title={r.node.qualifiedName ?? r.node.name}
                  disabled={r.node.kind === 'EXTERNAL'}
                  onClick={() => onReveal(r.node.id)}
                >
                  {r.node.name}
                </button>
                <span className="ml-auto shrink-0 text-[10.5px] text-muted-foreground">{KIND_LABEL[r.kind] ?? r.kind}</span>
              </div>
              {r.via && (
                <p className="truncate pl-5.5 font-mono text-[11px] text-muted-foreground" title={r.via.key}>
                  via {r.via.name}
                  {r.via.kind === 'METHOD' || r.via.kind === 'CONSTRUCTOR' ? '()' : ''}
                </p>
              )}
              <div className="flex items-center gap-2 pl-5.5 text-[11px]">
                <span className={res.className}>{res.label}</span>
                {r.attributes.methods && (
                  <span className="truncate font-mono text-muted-foreground" title={r.attributes.methods}>
                    {r.attributes.methods.split(',').slice(0, 3).join(', ')}
                    {r.attributes.methods.split(',').length > 3 ? '…' : ''}
                  </span>
                )}
                <span className="ml-auto shrink-0 text-muted-foreground tabular-nums">
                  {r.occurrences}× in source
                </span>
              </div>
              <ul className="flex flex-wrap gap-x-2 gap-y-0.5 pl-5.5">
                {r.evidence.map((ev, j) => (
                  <li key={j}>
                    <button
                      type="button"
                      onClick={() => onOpenSource({ path: ev.path, line: ev.line })}
                      className="font-mono text-[10.5px] text-muted-foreground hover:text-foreground hover:underline"
                      title={`${ev.origin} at ${ev.path}:${ev.line}`}
                    >
                      {ev.path.split('/').pop()}:{ev.line}
                    </button>
                  </li>
                ))}
              </ul>
            </li>
          )
        })}
      </ul>
      {relations.hasNextPage && (
        <Button variant="outline" size="sm" onClick={() => relations.fetchNextPage()} disabled={relations.isFetchingNextPage}>
          Load more
        </Button>
      )}
    </div>
  )
}

const CONTEXT_LINES = 12

function SourcePane({ snapshotId, target }: { snapshotId: string; target: SourceTarget }) {
  const anchor = target.range?.[0] ?? target.line ?? 1
  const end = target.range?.[1] ?? target.line ?? anchor
  const from = Math.max(1, anchor - CONTEXT_LINES)
  const to = Math.max(end, anchor) + CONTEXT_LINES
  const content = useFileContent(snapshotId, target.path, from, to)

  if (content.isPending) return <Spinner className="py-6" />
  if (content.isError) {
    return <ErrorState title="Source not available" message="This file was not stored for the snapshot." />
  }
  const c = content.data
  const highlighted = target.range
    ? Array.from({ length: target.range[1] - target.range[0] + 1 }, (_, i) => target.range![0] + i)
    : target.line
      ? [target.line]
      : []
  return (
    <div className="flex flex-col gap-2">
      <p className="truncate font-mono text-[11px] text-muted-foreground" title={c.path}>
        {c.path} <span className="opacity-70">· lines {c.startLine}–{c.endLine} of {c.totalLines}</span>
      </p>
      <CodeView text={c.text} language={c.language} firstLine={c.startLine} highlighted={highlighted} scrollTo={target.line} />
    </div>
  )
}
