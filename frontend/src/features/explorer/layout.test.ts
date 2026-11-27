import { describe, expect, it } from 'vitest'
import type { GraphView, ViewEdge, ViewNode } from '@/api/graph'
import { computeLayout, displayLabels, GLOBAL_LAYOUT_MAX_NODES, toElkGraph } from './layout'

const node = (id: number, kind: string, name: string, parentId: number | null, extra: Partial<ViewNode> = {}): ViewNode => ({
  id,
  key: `${kind}:${name}`,
  kind,
  name,
  qualifiedName: name,
  parentId,
  expanded: false,
  childCount: 0,
  test: false,
  role: null,
  layer: null,
  ...extra,
})

const edge = (source: number, target: number, relationships = 1): ViewEdge => ({
  source,
  target,
  relationships,
  occurrences: relationships,
  kinds: { CALLS: relationships },
  resolved: relationships,
  inferred: 0,
  external: 0,
})

const view = (nodes: ViewNode[], edges: ViewEdge[]): GraphView => ({
  nodes,
  edges,
  truncated: false,
  candidates: nodes.length,
  edgesTruncated: false,
  edgeCandidates: edges.length,
  elapsedMicros: 10,
})

// module(1) expanded > packages a(2, expanded) and b(3) ; a > types A(4), A2(5)
const sample = view(
  [
    node(1, 'MODULE', 'shop', null, { expanded: true, childCount: 2 }),
    node(2, 'PACKAGE', 'com.acme.shop.a', 1, { expanded: true, childCount: 2 }),
    node(3, 'PACKAGE', 'com.acme.shop.b', 1, { childCount: 1 }),
    node(4, 'CLASS', 'A', 2),
    node(5, 'CLASS', 'A2', 2),
  ],
  [edge(4, 3, 3), edge(4, 5)],
)

describe('displayLabels', () => {
  it('shows sibling packages relative to their shared prefix', () => {
    const labels = displayLabels(sample)
    expect(labels.get(2)).toBe('a')
    expect(labels.get(3)).toBe('b')
    expect(labels.get(4)).toBe('A')
  })

  it('keeps the last segment for the package that is the shared prefix itself', () => {
    const labels = displayLabels(
      view([node(1, 'PACKAGE', 'org.example', null), node(2, 'PACKAGE', 'org.example.owner', null)], []),
    )
    expect(labels.get(1)).toBe('example')
    expect(labels.get(2)).toBe('owner')
  })
})

describe('toElkGraph', () => {
  it('nests expanded nodes and routes every edge globally for small views', () => {
    const graph = toElkGraph(sample, 'RIGHT')
    expect(graph.layoutOptions?.['elk.hierarchyHandling']).toBe('INCLUDE_CHILDREN')
    const module = graph.children![0]!
    expect(module.id).toBe('1')
    const pkgA = module.children!.find((c) => c.id === '2')!
    expect(pkgA.children!.map((c) => c.id)).toEqual(['4', '5'])
    expect(module.children!.find((c) => c.id === '3')!.children).toBeUndefined()
    expect(graph.edges!.map((e) => e.id)).toEqual(['4->3', '4->5'])
  })

  it('uses per-container layout with rolled-up placement edges for large views', () => {
    const many = view(
      [
        ...sample.nodes,
        ...Array.from({ length: GLOBAL_LAYOUT_MAX_NODES }, (_, i) => node(100 + i, 'CLASS', `B${i}`, 3)),
      ].map((n) => (n.id === 3 ? { ...n, expanded: true, childCount: GLOBAL_LAYOUT_MAX_NODES } : n)),
      [edge(4, 100), edge(4, 5), edge(100, 101)],
    )
    const graph = toElkGraph(many, 'DOWN')
    expect(graph.layoutOptions?.['elk.hierarchyHandling']).toBe('SEPARATE_CHILDREN')
    const module = graph.children![0]!
    // A -> B0 crosses packages: the module gets a placement edge a -> b (positioning only).
    expect(module.edges!.map((e) => e.id)).toEqual(['placement:2->3'])
    // Edges between siblings stay real (and get routes) inside their own container.
    expect(module.children!.find((c) => c.id === '2')!.edges!.map((e) => e.id)).toEqual(['4->5'])
    expect(module.children!.find((c) => c.id === '3')!.edges!.map((e) => e.id)).toEqual(['100->101'])
  })
})

describe('computeLayout', () => {
  it('returns parents before children with relative positions and absolute routes', async () => {
    const layout = await computeLayout(sample, 'RIGHT')
    const order = layout.nodes.map((n) => n.node.id)
    expect(order.indexOf(1)).toBeLessThan(order.indexOf(2))
    expect(order.indexOf(2)).toBeLessThan(order.indexOf(4))

    const placed = new Map(layout.nodes.map((n) => [n.node.id, n]))
    expect(placed.get(1)!.container).toBe(true)
    expect(placed.get(3)!.container).toBe(false)
    expect(placed.get(4)!.parentId).toBe(2)
    expect(placed.get(2)!.label).toBe('a')

    // The route of A -> A2 ends at A2's absolute position (module + package + own offsets).
    const route = layout.routes.get('4->5')!
    expect(route.length).toBeGreaterThanOrEqual(2)
    const a2 = placed.get(5)!
    const pkg = placed.get(2)!
    const mod = placed.get(1)!
    const absX = mod.x + pkg.x + a2.x
    const end = route[route.length - 1]!
    expect(end.x).toBeGreaterThanOrEqual(absX - 1)
    expect(end.x).toBeLessThanOrEqual(absX + a2.width + 1)
  }, 20_000)
})
