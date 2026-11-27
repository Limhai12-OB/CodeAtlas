import { AlertTriangle, ExternalLink, FileCode2, Search, Webhook } from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { SnapshotView } from '@/api/analyses'
import { useEndpoints, useFlow, type EndpointView } from '@/api/architecture'
import { useNodeDetail } from '@/api/graph'
import { Parameters } from '@/components/Parameters'
import { SnapshotGate } from '@/components/SnapshotGate'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { httpMethodStyle } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { FlowDiagram } from './FlowDiagram'

/** API Explorer: every HTTP endpoint with its handler, parameters and request flow. */
export function ApiExplorerPage() {
  return (
    <SnapshotGate icon={Webhook} emptyText="The API Explorer lists the HTTP endpoints found by a completed analysis.">
      {(snapshot) => <ApiExplorer key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

function ApiExplorer({ snapshot }: { snapshot: SnapshotView }) {
  const endpoints = useEndpoints(snapshot.id)
  const [search, setSearch] = useSearchParams()
  const [filter, setFilter] = useState('')

  const selectedId = Number(search.get('endpoint')) || null
  const select = (id: number) =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      next.set('endpoint', String(id))
      return next
    })

  const filtered = useMemo(() => {
    const q = filter.trim().toLowerCase()
    const list = endpoints.data ?? []
    return q
      ? list.filter((e) =>
          `${e.httpMethod} ${e.path} ${e.controller.name} ${e.handler.name}`.toLowerCase().includes(q),
        )
      : list
  }, [endpoints.data, filter])

  const groups = useMemo(() => {
    const byController = new Map<number, { name: string; items: EndpointView[] }>()
    for (const e of filtered) {
      const g = byController.get(e.controller.id) ?? { name: e.controller.name, items: [] }
      g.items.push(e)
      byController.set(e.controller.id, g)
    }
    return [...byController.values()].sort((a, b) => a.name.localeCompare(b.name))
  }, [filtered])

  if (endpoints.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (endpoints.isError) return <ErrorState message={endpoints.error.message} onRetry={() => endpoints.refetch()} />

  if (endpoints.data.length === 0) {
    return (
      <div className="flex h-full flex-col items-center justify-center gap-2 px-6 text-center">
        <Webhook className="size-6 text-muted-foreground" aria-hidden="true" />
        <p className="font-medium">No HTTP endpoints found</p>
        <p className="max-w-md text-muted-foreground">
          Endpoints are detected from Spring <code className="font-mono text-xs">@RequestMapping</code>,{' '}
          <code className="font-mono text-xs">@GetMapping</code>, … on <code className="font-mono text-xs">@Controller</code>{' '}
          and <code className="font-mono text-xs">@RestController</code> classes. This analysis found none.
        </p>
      </div>
    )
  }

  const selected = endpoints.data.find((e) => e.id === selectedId) ?? null

  return (
    <div className="flex h-full min-h-0">
      <nav aria-label="Endpoints" className="flex w-[380px] shrink-0 flex-col border-r">
        <div className="flex items-center gap-2 border-b p-3">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground" />
            <Input
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
              placeholder="Filter by path, method or controller"
              aria-label="Filter endpoints"
              className="h-8 pl-8 text-[13px]"
            />
          </div>
          <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
            {filtered.length === endpoints.data.length ? endpoints.data.length : `${filtered.length} / ${endpoints.data.length}`}
          </span>
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto py-1">
          {groups.map((g) => (
            <section key={g.name} aria-label={g.name} className="py-1">
              <h3 className="px-3 py-1 text-[11px] font-medium text-muted-foreground">{g.name}</h3>
              <ul>
                {g.items.map((e) => (
                  <li key={e.id}>
                    <button
                      type="button"
                      onClick={() => select(e.id)}
                      aria-current={e.id === selectedId ? 'true' : undefined}
                      className={cn(
                        'flex w-full items-center gap-2 px-3 py-1.5 text-left hover:bg-accent/60',
                        e.id === selectedId && 'bg-accent',
                      )}
                    >
                      <MethodBadge method={e.httpMethod} />
                      <span className="truncate font-mono text-[12.5px]">{e.path}</span>
                      {e.dynamicPath && (
                        <AlertTriangle className="ml-auto size-3.5 shrink-0 text-amber-500" aria-label="Path not fully known" />
                      )}
                    </button>
                  </li>
                ))}
              </ul>
            </section>
          ))}
          {filtered.length === 0 && <p className="px-3 py-6 text-center text-muted-foreground">No endpoint matches.</p>}
        </div>
      </nav>
      <main key={selected?.id ?? 'none'} className="min-w-0 flex-1 overflow-y-auto">
        {selected ? (
          <EndpointDetail key={selected.id} snapshotId={snapshot.id} endpoint={selected} />
        ) : (
          <div className="grid h-full place-items-center px-6 text-center text-muted-foreground">
            Select an endpoint to see its handler, parameters and request flow.
          </div>
        )}
      </main>
    </div>
  )
}

function MethodBadge({ method }: { method: string }) {
  return (
    <span className={cn('w-14 shrink-0 rounded px-1 py-0.5 text-center font-mono text-[10.5px] font-semibold', httpMethodStyle(method))}>
      {method}
    </span>
  )
}

function EndpointDetail({ snapshotId, endpoint }: { snapshotId: string; endpoint: EndpointView }) {
  const { projectId } = useParams()
  const [steps, setSteps] = useState(6)
  const detail = useNodeDetail(snapshotId, endpoint.handler.id)
  const flow = useFlow(snapshotId, endpoint.id, steps)
  const explorerHref = (nodeId: number) => `/p/${projectId}/explorer?snapshot=${snapshotId}&node=${nodeId}`
  const location = endpoint.handler.location

  return (
    <article className="flex max-w-5xl flex-col gap-6 p-6" aria-label={`${endpoint.httpMethod} ${endpoint.path}`}>
      <header className="flex flex-col gap-2">
        <h1 className="flex items-center gap-2.5 text-lg font-semibold">
          <MethodBadge method={endpoint.httpMethod} />
          <span className="font-mono">{endpoint.path}</span>
        </h1>
        <p className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[13px] text-muted-foreground">
          <span>
            Handled by <span className="font-mono text-foreground">{endpoint.controller.name}.{endpoint.handler.name}()</span>
          </span>
          {location && (
            <span className="inline-flex items-center gap-1 font-mono text-xs">
              <FileCode2 className="size-3.5" aria-hidden="true" />
              {location.path.split('/').pop()}
              {location.startLine !== null && `:${location.startLine}`}
            </span>
          )}
          <Button asChild variant="outline" size="sm" className="h-7">
            <Link to={explorerHref(endpoint.handler.id)}>
              Open in explorer <ExternalLink className="size-3" aria-hidden="true" />
            </Link>
          </Button>
        </p>
        {(endpoint.consumes || endpoint.produces) && (
          <p className="text-xs text-muted-foreground">
            {endpoint.consumes && <>Consumes <span className="font-mono">{endpoint.consumes}</span></>}
            {endpoint.consumes && endpoint.produces && ' · '}
            {endpoint.produces && <>Produces <span className="font-mono">{endpoint.produces}</span></>}
          </p>
        )}
        {endpoint.dynamicPath && (
          <p role="note" className="flex items-start gap-2 rounded-md border border-amber-500/40 bg-amber-500/5 px-3 py-2 text-[13px]">
            <AlertTriangle className="mt-0.5 size-4 shrink-0 text-amber-500" aria-hidden="true" />
            Part of this path is not a compile-time constant, so it is shown as written in the source ({'{?…}'}) rather than guessed.
          </p>
        )}
      </header>

      <section aria-label="Handler parameters" className="text-[13px]">
        {detail.isPending ? (
          <Spinner />
        ) : detail.isError ? (
          <ErrorState message={detail.error.message} onRetry={() => detail.refetch()} />
        ) : detail.data.parameters.length ? (
          <Parameters parameters={detail.data.parameters} />
        ) : (
          <p className="text-muted-foreground">The handler takes no parameters.</p>
        )}
      </section>

      <section aria-labelledby="flow-heading" className="flex flex-col gap-2">
        <div className="flex items-baseline gap-3">
          <h2 id="flow-heading" className="text-sm font-medium">
            Request flow
          </h2>
          <span className="text-xs text-muted-foreground">
            Calls from the handler, interface calls continued into implementations, repositories to entities and tables.
          </span>
        </div>
        {flow.isPending ? (
          <Spinner />
        ) : flow.isError ? (
          <ErrorState message={flow.error.message} onRetry={() => flow.refetch()} />
        ) : (
          <>
            <FlowDiagram flow={flow.data} explorerHref={explorerHref} />
            <FlowLegend />
            {flow.data.truncated && (
              <p className="text-xs text-muted-foreground">
                The flow continues beyond {steps} steps or {80} types.{' '}
                {steps < 12 && (
                  <button type="button" className="underline underline-offset-2 hover:text-foreground" onClick={() => setSteps(12)}>
                    Show up to 12 steps
                  </button>
                )}
              </p>
            )}
            {flow.data.nodes.length === 1 && (
              <p className="text-xs text-muted-foreground">
                The handler calls no other application code (calls into libraries are not part of the flow).
              </p>
            )}
          </>
        )}
      </section>
    </article>
  )
}

function FlowLegend() {
  const items = [
    ['Calls', 'border-foreground/45'],
    ['Implemented by (inferred)', 'border-dashed border-violet-500/70'],
    ['Manages entity / maps to table', 'border-dotted border-amber-500/70'],
  ] as const
  return (
    <ul className="flex flex-wrap gap-4 text-[11px] text-muted-foreground" aria-label="Legend">
      {items.map(([label, style]) => (
        <li key={label} className="flex items-center gap-1.5">
          <span className={cn('w-6 border-t-2', style)} aria-hidden="true" />
          {label}
        </li>
      ))}
    </ul>
  )
}
