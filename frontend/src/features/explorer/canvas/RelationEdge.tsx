import { BaseEdge, EdgeLabelRenderer, getBezierPath, Position, type Edge, type EdgeProps } from '@xyflow/react'
import { memo } from 'react'
import type { ViewEdge } from '@/api/graph'
import { cn } from '@/lib/utils'

export interface RelationEdgeData extends Record<string, unknown> {
  edge: ViewEdge
  /** Precomputed orthogonal route (absolute coordinates); falls back to a bezier between handles. */
  points?: { x: number; y: number }[]
  highlighted: boolean
  dimmed: boolean
  showLabel: boolean
}

export type CanvasEdge = Edge<RelationEdgeData>

const CORNER = 6
const ARROW_LENGTH = 7
const ARROW_HALF_WIDTH = 3.5

/**
 * Arrowhead as a plain filled path. SVG `marker-end` looks the same but is repainted per edge on every
 * zoom step; with ~700 edges that alone dropped zooming from 120 to ~24 fps (measured in M5).
 */
function arrowHead(tip: { x: number; y: number }, from: { x: number; y: number }): string {
  const len = Math.hypot(tip.x - from.x, tip.y - from.y) || 1
  const dx = (tip.x - from.x) / len
  const dy = (tip.y - from.y) / len
  const bx = tip.x - dx * ARROW_LENGTH
  const by = tip.y - dy * ARROW_LENGTH
  return `M ${tip.x} ${tip.y} L ${bx - dy * ARROW_HALF_WIDTH} ${by + dx * ARROW_HALF_WIDTH} L ${bx + dy * ARROW_HALF_WIDTH} ${by - dx * ARROW_HALF_WIDTH} Z`
}

/** Direction an edge arrives from when only the target handle side is known (bezier fallback). */
function approach(target: { x: number; y: number }, position: Position): { x: number; y: number } {
  switch (position) {
    case Position.Left:
      return { x: target.x - 10, y: target.y }
    case Position.Right:
      return { x: target.x + 10, y: target.y }
    case Position.Top:
      return { x: target.x, y: target.y - 10 }
    default:
      return { x: target.x, y: target.y + 10 }
  }
}

/** SVG path through orthogonal points with rounded corners; label sits at the middle of the route. */
function roundedPath(points: { x: number; y: number }[]): [string, number, number] {
  let d = `M ${points[0]!.x} ${points[0]!.y}`
  for (let i = 1; i < points.length - 1; i++) {
    const prev = points[i - 1]!
    const p = points[i]!
    const next = points[i + 1]!
    const inLen = Math.hypot(p.x - prev.x, p.y - prev.y)
    const outLen = Math.hypot(next.x - p.x, next.y - p.y)
    const r = Math.min(CORNER, inLen / 2, outLen / 2)
    const a = { x: p.x - ((p.x - prev.x) / (inLen || 1)) * r, y: p.y - ((p.y - prev.y) / (inLen || 1)) * r }
    const b = { x: p.x + ((next.x - p.x) / (outLen || 1)) * r, y: p.y + ((next.y - p.y) / (outLen || 1)) * r }
    d += ` L ${a.x} ${a.y} Q ${p.x} ${p.y} ${b.x} ${b.y}`
  }
  const last = points[points.length - 1]!
  d += ` L ${last.x} ${last.y}`

  // Midpoint along the polyline.
  const lengths = points.slice(1).map((p, i) => Math.hypot(p.x - points[i]!.x, p.y - points[i]!.y))
  let remaining = lengths.reduce((a, b) => a + b, 0) / 2
  for (let i = 0; i < lengths.length; i++) {
    if (remaining <= lengths[i]!) {
      const t = lengths[i] === 0 ? 0 : remaining / lengths[i]!
      const a = points[i]!
      const b = points[i + 1]!
      return [d, a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t]
    }
    remaining -= lengths[i]!
  }
  return [d, last.x, last.y]
}

/**
 * Merged relationships between two visible nodes. Thickness grows with the number of underlying
 * relationships; edges backed only by inferred evidence are dashed; library edges are lighter.
 */
export const RelationEdge = memo(function RelationEdge(props: EdgeProps<CanvasEdge>) {
  const { sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, data } = props
  if (!data) return null
  const [path, labelX, labelY] =
    data.points && data.points.length >= 2
      ? roundedPath(data.points)
      : getBezierPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition })
  const { edge, highlighted, dimmed, showLabel } = data
  const width = Math.min(4, 1 + Math.log2(Math.max(1, edge.relationships)) * 0.55)
  const inferredOnly = edge.resolved === 0 && edge.inferred > 0
  const libraryOnly = edge.resolved === 0 && edge.inferred === 0 && edge.external > 0
  const points = data.points && data.points.length >= 2 ? data.points : null
  const tip = points ? points[points.length - 1]! : { x: targetX, y: targetY }
  const arrow = arrowHead(tip, points ? points[points.length - 2]! : approach(tip, targetPosition))
  const color = highlighted
    ? 'var(--primary)'
    : libraryOnly
      ? 'color-mix(in oklch, var(--muted-foreground) 45%, transparent)'
      : 'var(--muted-foreground)'
  const opacity = dimmed ? 0.12 : highlighted ? 1 : 0.55
  const kinds = Object.entries(edge.kinds)
    .map(([k, n]) => `${n} ${k.toLowerCase()}`)
    .join(', ')

  return (
    <>
      <BaseEdge
        path={path}
        style={{
          strokeWidth: highlighted ? width + 0.6 : width,
          stroke: color,
          strokeDasharray: inferredOnly ? '5 4' : undefined,
          opacity,
        }}
        interactionWidth={12}
      />
      <path d={arrow} fill={color} opacity={opacity} pointerEvents="none" />
      {(showLabel || highlighted) && edge.relationships > 1 && !dimmed && (
        <EdgeLabelRenderer>
          <div
            className={cn(
              'nodrag nopan pointer-events-auto absolute rounded-full border bg-background px-1.5 font-mono text-[10px] tabular-nums',
              highlighted ? 'border-primary/50 text-foreground' : 'text-muted-foreground',
            )}
            style={{ transform: `translate(-50%, -50%) translate(${labelX}px, ${labelY}px)` }}
            title={`${kinds} · ${edge.occurrences} source locations`}
          >
            {edge.relationships}
          </div>
        </EdgeLabelRenderer>
      )}
    </>
  )
})
