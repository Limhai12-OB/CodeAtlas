import type { FlowView } from '@/api/architecture'

export const FLOW_NODE = { width: 196, height: 46 }
const GAP_X = 72
const GAP_Y = 18
const PAD = 16

export interface PlacedFlowNode {
  id: number
  x: number
  y: number
}

export interface FlowLayout {
  nodes: Map<number, PlacedFlowNode>
  width: number
  height: number
}

/**
 * Columns by step (hops from the controller); nodes in a column keep the server's order and are
 * centred against the tallest column. Flows are small (≤ 80 nodes), so no layout engine is needed.
 */
export function layoutFlow(flow: FlowView): FlowLayout {
  const columns = new Map<number, number[]>()
  for (const n of flow.nodes) {
    columns.set(n.step, [...(columns.get(n.step) ?? []), n.id])
  }
  const steps = [...columns.keys()].sort((a, b) => a - b)
  const tallest = Math.max(1, ...[...columns.values()].map((c) => c.length))
  const fullHeight = tallest * FLOW_NODE.height + (tallest - 1) * GAP_Y
  const nodes = new Map<number, PlacedFlowNode>()
  steps.forEach((step, col) => {
    const ids = columns.get(step)!
    const height = ids.length * FLOW_NODE.height + (ids.length - 1) * GAP_Y
    const top = PAD + (fullHeight - height) / 2
    ids.forEach((id, row) => {
      nodes.set(id, { id, x: PAD + col * (FLOW_NODE.width + GAP_X), y: top + row * (FLOW_NODE.height + GAP_Y) })
    })
  })
  return {
    nodes,
    width: PAD * 2 + steps.length * FLOW_NODE.width + Math.max(0, steps.length - 1) * GAP_X + 70, // + same-column arcs
    height: PAD * 2 + fullHeight,
  }
}

/** Where an edge ends, and the direction its arrowhead points ('right', 'left' or 'up'). */
export function flowEdgeTip(from: PlacedFlowNode, to: PlacedFlowNode): { x: number; y: number; pointing: 'right' | 'left' | 'up' } {
  const { width, height } = FLOW_NODE
  if (to.x > from.x) return { x: to.x, y: to.y + height / 2, pointing: 'right' }
  if (to.x === from.x) return { x: to.x + width, y: to.y + height / 2, pointing: 'left' }
  return { x: to.x + width / 2, y: to.y + height, pointing: 'up' }
}

/**
 * Forward edges as horizontal S-curves; edges within a column arc out to the right (never through the
 * nodes between them); edges to an earlier column loop underneath.
 */
export function flowEdgePath(from: PlacedFlowNode, to: PlacedFlowNode): string {
  const { width, height } = FLOW_NODE
  if (to.x > from.x) {
    const x1 = from.x + width
    const y1 = from.y + height / 2
    const x2 = to.x
    const y2 = to.y + height / 2
    const mid = (x1 + x2) / 2
    return `M ${x1} ${y1} C ${mid} ${y1}, ${mid} ${y2}, ${x2} ${y2}`
  }
  if (to.x === from.x) {
    const x = from.x + width
    const y1 = from.y + height / 2
    const y2 = to.y + height / 2
    const bulge = 28 + Math.min(40, Math.abs(y2 - y1) / 6)
    return `M ${x} ${y1} C ${x + bulge} ${y1}, ${x + bulge} ${y2}, ${x} ${y2}`
  }
  const x1 = from.x + width / 2
  const y1 = from.y + height
  const x2 = to.x + width / 2
  const y2 = to.y + height
  const dip = Math.max(y1, y2) + 36
  return `M ${x1} ${y1} C ${x1} ${dip}, ${x2} ${dip}, ${x2} ${y2}`
}
