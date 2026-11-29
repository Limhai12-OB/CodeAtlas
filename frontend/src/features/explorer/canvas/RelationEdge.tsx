import { BaseEdge, EdgeLabelRenderer, getBezierPath, Position, type Edge, type EdgeProps } from '@xyflow/react'
import { memo, useContext } from 'react'
import type { ViewEdge } from '@/api/graph'
import { cn } from '@/lib/utils'
import { CanvasActions } from './context'
import { arrowHead, describeKinds, EDGE_COLORS, lineWidth, roundedPath } from './edges'

/**
 * How a line relates to what the user is looking at:
 * `out` the focused node depends on it, `in` it depends on the focused node, `focus` the line itself is hovered or
 * selected. Null when nothing is focused or the line is unrelated.
 */
export type EdgeRole = 'out' | 'in' | 'focus' | null

export interface RelationEdgeData extends Record<string, unknown> {
  edge: ViewEdge
  /** Precomputed orthogonal route (absolute coordinates); falls back to a bezier between handles. */
  points?: { x: number; y: number }[]
  role: EdgeRole
  showLabel: boolean
}

export type CanvasEdge = Edge<RelationEdgeData>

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

/**
 * Merged relationships between two visible nodes. Thickness grows with the number of underlying
 * relationships; edges backed only by inferred evidence are dashed; library edges are lighter. Lines related
 * to the focus are coloured by direction and animated from source to target.
 */
export const RelationEdge = memo(function RelationEdge(props: EdgeProps<CanvasEdge>) {
  const { sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, data } = props
  const { selectEdge } = useContext(CanvasActions)
  if (!data) return null
  const [path, labelX, labelY] =
    data.points && data.points.length >= 2
      ? roundedPath(data.points)
      : getBezierPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition })
  const { edge, role, showLabel } = data
  const active = role !== null
  const width = lineWidth(edge.relationships)
  const inferredOnly = edge.resolved === 0 && edge.inferred > 0
  const libraryOnly = edge.resolved === 0 && edge.inferred === 0 && edge.external > 0
  const points = data.points && data.points.length >= 2 ? data.points : null
  const tip = points ? points[points.length - 1]! : { x: targetX, y: targetY }
  const from = points ? points[points.length - 2]! : approach(tip, targetPosition)
  const arrow = arrowHead(tip, from, 7, 3.5)
  const color = libraryOnly ? EDGE_COLORS.library : EDGE_COLORS.idle
  const labelColor = role ? EDGE_COLORS[role] : undefined
  const opacity = 0.55

  return (
    <>
      {/* Base layer: the same look whatever is focused; related lines are redrawn by FocusOverlay. */}
      <BaseEdge
        path={path}
        style={{ strokeWidth: width, stroke: color, strokeDasharray: inferredOnly ? '5 4' : undefined, opacity }}
        interactionWidth={18}
      />
      <path d={arrow} fill={color} opacity={opacity} pointerEvents="none" />
      {(showLabel || active) && edge.relationships > 1 && (
        <EdgeLabelRenderer>
          <button
            type="button"
            className={cn(
              'ca-edge-label nodrag nopan pointer-events-auto absolute rounded-full border bg-background px-1.5 font-mono text-[10px] tabular-nums hover:border-primary',
              active && 'ca-related',
              active ? 'border-current font-semibold text-foreground' : 'text-muted-foreground',
            )}
            style={{ transform: `translate(-50%, -50%) translate(${labelX}px, ${labelY}px)`, color: labelColor }}
            aria-label={`${edge.relationships} relationships: ${describeKinds(edge.kinds)}. Show details`}
            onClick={(e) => {
              e.stopPropagation()
              selectEdge(edge.source, edge.target)
            }}
          >
            {edge.relationships}
          </button>
        </EdgeLabelRenderer>
      )}
    </>
  )
})
