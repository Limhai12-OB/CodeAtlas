import type { Layout } from '../layout'
import type { EdgeRef } from '../state'
import type { EdgeRole } from './RelationEdge'

export type Hover = { kind: 'node'; id: number } | { kind: 'edge'; source: number; target: number } | null

export const edgeId = (source: number, target: number) => `${source}->${target}`

/**
 * What is highlighted: the hovered line or box, otherwise the selected one. A box highlights the lines it
 * depends on (`out`) and the lines that depend on it (`in`); a line highlights itself and its two ends.
 */
export function highlight(layout: Layout, hover: Hover, selectedId: number | null, selectedEdge: EdgeRef | null) {
  const focus: Hover =
    hover ??
    (selectedEdge ? { kind: 'edge', ...selectedEdge } : selectedId !== null ? { kind: 'node', id: selectedId } : null)
  const roles = new Map<string, EdgeRole>()
  const related = new Set<number>()
  if (focus?.kind === 'edge') {
    roles.set(edgeId(focus.source, focus.target), 'focus')
    related.add(focus.source).add(focus.target)
  } else if (focus?.kind === 'node') {
    related.add(focus.id)
    for (const e of layout.edges) {
      if (e.source === focus.id) {
        roles.set(edgeId(e.source, e.target), 'out')
        related.add(e.target)
      } else if (e.target === focus.id) {
        roles.set(edgeId(e.source, e.target), 'in')
        related.add(e.source)
      }
    }
  }
  return { focus, roles, related }
}
