import { useMemo } from 'react'
import { Link } from 'react-router'
import type { FlowView } from '@/api/architecture'
import { edgeKindLabel, LAYERS, roleLabel } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { KindBadge } from '@/features/explorer/canvas/KindBadge'
import { FLOW_NODE, flowEdgePath, flowEdgeTip, layoutFlow } from './flowLayout'

interface Props {
  flow: FlowView
  /** Builds the explorer link for a node; tables have no place in the explorer and are not linked. */
  explorerHref: (nodeId: number) => string
}

const EDGE_STYLE: Record<string, string> = {
  CALLS: 'stroke-foreground/45',
  IMPLEMENTED_BY: 'stroke-violet-500/70 [stroke-dasharray:5_4]',
  MANAGES: 'stroke-amber-500/70 [stroke-dasharray:2_3]',
  MAPS_TO: 'stroke-emerald-500/70 [stroke-dasharray:2_3]',
}

/** What a request reaches: controller → services (and their implementations) → repositories → entities → tables. */
export function FlowDiagram({ flow, explorerHref }: Props) {
  const layout = useMemo(() => layoutFlow(flow), [flow])
  const byId = useMemo(() => new Map(flow.nodes.map((n) => [n.id, n])), [flow])

  return (
    <div className="overflow-auto rounded-lg border bg-muted/20">
      <svg
        width={layout.width}
        height={layout.height + 40}
        role="group"
        aria-label={`Request flow with ${flow.nodes.length} steps`}
        className="block"
      >
        <g fill="none" strokeWidth={1.4}>
          {flow.edges.map((e) => {
            const from = layout.nodes.get(e.source)
            const to = layout.nodes.get(e.target)
            if (!from || !to) return null
            const d = flowEdgePath(from, to)
            const label =
              `${byId.get(e.source)?.name} ${edgeKindLabel(e.kind).toLowerCase()} ${byId.get(e.target)?.name}` +
              (e.methods.length ? `: ${e.methods.join(', ')}` : '') +
              (e.inferred ? ' (inferred)' : '')
            const tip = flowEdgeTip(from, to)
            const head =
              tip.pointing === 'right'
                ? `M ${tip.x - 7} ${tip.y - 4} L ${tip.x} ${tip.y} L ${tip.x - 7} ${tip.y + 4}`
                : tip.pointing === 'left'
                  ? `M ${tip.x + 7} ${tip.y - 4} L ${tip.x} ${tip.y} L ${tip.x + 7} ${tip.y + 4}`
                  : `M ${tip.x - 4} ${tip.y + 7} L ${tip.x} ${tip.y} L ${tip.x + 4} ${tip.y + 7}`
            return (
              <g key={`${e.source}-${e.target}-${e.kind}`} data-testid="flow-edge" data-kind={e.kind}>
                <title>{label}</title>
                <path d={d} className={cn(EDGE_STYLE[e.kind] ?? 'stroke-foreground/45', e.inferred && e.kind === 'CALLS' && '[stroke-dasharray:4_3]')} />
                {/* Arrowheads as plain paths: SVG markers are slow to render (decision #38). */}
                <path
                  d={head}
                  className={EDGE_STYLE[e.kind] ?? 'stroke-foreground/45'}
                  style={{ strokeDasharray: 'none' }}
                />
              </g>
            )
          })}
        </g>
        {flow.nodes.map((n) => {
          const p = layout.nodes.get(n.id)!
          const layer = n.layer ? LAYERS[n.layer] : undefined
          const body = (
            <div
              className={cn(
                'flex h-full w-full flex-col justify-center rounded-md border bg-card px-2.5 shadow-xs',
                layer && cn('border-l-[3px]', layer.stripe),
                n.kind === 'TABLE' && 'border-dashed bg-transparent shadow-none',
              )}
            >
              <div className="flex min-w-0 items-center gap-1.5">
                {n.kind !== 'TABLE' && <KindBadge kind={n.kind} />}
                <span className={cn('truncate text-[12.5px] font-medium', n.kind === 'TABLE' && 'font-mono')} title={n.qualifiedName ?? n.name}>
                  {n.name}
                </span>
              </div>
              <span className="truncate text-[10.5px] text-muted-foreground">
                {n.kind === 'TABLE' ? 'table' : n.role ? roleLabel(n.role).toLowerCase() : n.kind.toLowerCase()}
              </span>
            </div>
          )
          return (
            <foreignObject key={n.id} x={p.x} y={p.y} width={FLOW_NODE.width} height={FLOW_NODE.height}>
              {n.kind === 'TABLE' ? (
                <div className="h-full" aria-label={`Table ${n.name}`}>
                  {body}
                </div>
              ) : (
                <Link
                  to={explorerHref(n.id)}
                  className="block h-full rounded-md focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none hover:[&>div]:bg-accent/60"
                  aria-label={`${n.name}${n.role ? `, ${roleLabel(n.role).toLowerCase()}` : ''}: open in explorer`}
                >
                  {body}
                </Link>
              )}
            </foreignObject>
          )
        })}
      </svg>
    </div>
  )
}
