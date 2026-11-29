import { describe, expect, it } from 'vitest'
import type { Layout } from '../layout'
import { highlight } from './highlight'

const edge = (source: number, target: number) => ({
  source,
  target,
  relationships: 1,
  occurrences: 1,
  kinds: { CALLS: 1 },
  resolved: 1,
  inferred: 0,
  external: 0,
})

// a → b → c, d → b
const layout = { nodes: [], edges: [edge(1, 2), edge(2, 3), edge(4, 2)], routes: new Map(), width: 0, height: 0 } as unknown as Layout

describe('explorer highlighting', () => {
  it('a focused box lights the lines it depends on and the lines that depend on it', () => {
    const { roles, related } = highlight(layout, { kind: 'node', id: 2 }, null, null)
    expect(Object.fromEntries(roles)).toEqual({ '2->3': 'out', '1->2': 'in', '4->2': 'in' })
    expect([...related].sort()).toEqual([1, 2, 3, 4])
  })

  it('a focused line lights itself and its two ends only', () => {
    const { roles, related } = highlight(layout, { kind: 'edge', source: 1, target: 2 }, null, null)
    expect(Object.fromEntries(roles)).toEqual({ '1->2': 'focus' })
    expect([...related].sort()).toEqual([1, 2])
  })

  it('hover wins over the selection, and the selection shows when nothing is hovered', () => {
    expect(highlight(layout, { kind: 'node', id: 3 }, 1, null).focus).toEqual({ kind: 'node', id: 3 })
    expect(highlight(layout, null, 1, null).focus).toEqual({ kind: 'node', id: 1 })
    expect(highlight(layout, null, null, { source: 4, target: 2 }).focus).toEqual({ kind: 'edge', source: 4, target: 2 })
    expect(highlight(layout, null, null, null)).toMatchObject({ focus: null, roles: new Map(), related: new Set() })
  })
})
