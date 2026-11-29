import { getBezierPath, Position, ViewportPortal } from '@xyflow/react'
import { memo, useMemo } from 'react'
import type { Layout } from '../layout'
import type { LayoutDirection } from '../state'
import { arrowHead, EDGE_COLORS, lineWidth, roundedPath } from './edges'
import { edgeId } from './highlight'
import type { EdgeRole } from './RelationEdge'

interface Props {
  layout: Layout
  roles: Map<string, EdgeRole>
  direction: LayoutDirection
}

/**
 * The lines related to the focus, drawn bright above the dimmed line layer (decision #66). Dimming the
 * whole line layer once is a single composited opacity; fading hundreds of lines one by one cost ~50 ms
 * per hover on mybatis-3 (578 lines), this costs about one frame.
 */
export const FocusOverlay = memo(function FocusOverlay({ layout, roles, direction }: Props) {
  // Absolute box positions (layout positions are relative to the parent box; parents come first).
  const boxes = useMemo(() => {
    const abs = new Map<number, { x: number; y: number; w: number; h: number }>()
    for (const p of layout.nodes) {
      const parent = p.parentId === null ? undefined : abs.get(p.parentId)
      abs.set(p.node.id, { x: p.x + (parent?.x ?? 0), y: p.y + (parent?.y ?? 0), w: p.width, h: p.height })
    }
    return abs
  }, [layout])

  if (roles.size === 0) return null
  const right = direction === 'RIGHT'
  const lines = layout.edges.flatMap((e) => {
    const id = edgeId(e.source, e.target)
    const role = roles.get(id)
    if (!role) return []
    const points = layout.routes.get(id)
    let path: string
    let tip: { x: number; y: number }
    let from: { x: number; y: number }
    if (points && points.length >= 2) {
      path = roundedPath(points)[0]
      tip = points[points.length - 1]!
      from = points[points.length - 2]!
    } else {
      // Same handles and curve as the base line (see Handles in nodes.tsx).
      const s = boxes.get(e.source)
      const t = boxes.get(e.target)
      if (!s || !t) return []
      const sourceX = right ? s.x + s.w : s.x + s.w / 2
      const sourceY = right ? s.y + s.h / 2 : s.y + s.h
      const targetX = right ? t.x : t.x + t.w / 2
      const targetY = right ? t.y + t.h / 2 : t.y
      path = getBezierPath({
        sourceX,
        sourceY,
        targetX,
        targetY,
        sourcePosition: right ? Position.Right : Position.Bottom,
        targetPosition: right ? Position.Left : Position.Top,
      })[0]
      tip = { x: targetX, y: targetY }
      from = right ? { x: targetX - 10, y: targetY } : { x: targetX, y: targetY - 10 }
    }
    const color = EDGE_COLORS[role]
    const width = lineWidth(e.relationships) + (role === 'focus' ? 1.4 : 0.8)
    return [
      <g key={id} data-testid="focus-line" data-role={role}>
        <path d={path} fill="none" stroke={color} strokeWidth={width} className="ca-edge-flow" />
        <path d={arrowHead(tip, from, 10, 5)} fill={color} />
      </g>,
    ]
  })
  return (
    <ViewportPortal>
      <svg
        aria-hidden="true"
        width={1}
        height={1}
        style={{ position: 'absolute', left: 0, top: 0, overflow: 'visible', pointerEvents: 'none' }}
      >
        {lines}
      </svg>
    </ViewportPortal>
  )
})
