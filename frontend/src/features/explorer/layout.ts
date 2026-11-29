import type { ElkExtendedEdge, ElkNode } from 'elkjs/lib/elk-api'
import ELK from 'elkjs/lib/elk-api'
import type { GraphView, ViewEdge, ViewNode } from '@/api/graph'
import type { LayoutDirection } from './state'

/** Geometry of one laid-out node; positions are relative to the parent container (XYFlow convention). */
export interface PlacedNode {
  node: ViewNode
  /** Display label (packages are shown relative to the prefix they share with their siblings). */
  label: string
  x: number
  y: number
  width: number
  height: number
  /** Visible, expanded parent rendered as the enclosing box. */
  parentId: number | null
  container: boolean
}

export interface Point {
  x: number
  y: number
}

export interface Layout {
  nodes: PlacedNode[]
  edges: ViewEdge[]
  /** ELK's obstacle-avoiding orthogonal routes, in absolute canvas coordinates, keyed "source->target". */
  routes: Map<string, Point[]>
}

export const CONTAINER_HEADER = 34
const CONTAINER_PADDING = 14

type ElkEngine = InstanceType<typeof ELK>

let engine: Promise<ElkEngine> | null = null

/**
 * ELK runs in a Web Worker in the browser so layout never blocks the UI thread. Where workers are
 * unavailable (tests, very old browsers) the same algorithm runs in-process.
 */
function elk(): Promise<ElkEngine> {
  engine ??= (async () => {
    if (typeof Worker !== 'undefined') {
      const { default: workerUrl } = await import('elkjs/lib/elk-worker.min.js?url')
      return new ELK({ workerUrl })
    }
    const { default: Bundled } = await import('elkjs/lib/elk.bundled.js')
    return new Bundled() as ElkEngine
  })()
  return engine
}

/** Approximate rendered width of a label (Inter at 13px) without touching the DOM. */
export function labelWidth(text: string, charWidth = 7.4): number {
  return Math.ceil(text.length * charWidth)
}

/**
 * Sibling packages usually share a long prefix (org.springframework.samples.petclinic.…), which would
 * make every label truncate to the same text. Show each package relative to that shared prefix.
 */
export function displayLabels(view: GraphView): Map<number, string> {
  const labels = new Map<number, string>()
  const groups = new Map<number | null, ViewNode[]>()
  for (const node of view.nodes) {
    labels.set(node.id, node.name)
    if (node.kind === 'PACKAGE') groups.set(node.parentId, [...(groups.get(node.parentId) ?? []), node])
  }
  for (const packages of groups.values()) {
    if (packages.length < 2) continue
    const split = packages.map((p) => p.name.split('.'))
    let common = 0
    while (split.every((s) => s.length > common && s[common] === split[0]![common])) common++
    for (let i = 0; i < packages.length; i++) {
      const rest = split[i]!.slice(common)
      // The package that *is* the shared prefix keeps its last segment.
      labels.set(packages[i]!.id, rest.length > 0 ? rest.join('.') : split[i]!.slice(-1).join('.'))
    }
  }
  return labels
}

export function leafSize(node: ViewNode, label: string = node.name): { width: number; height: number } {
  const member = node.kind === 'METHOD' || node.kind === 'CONSTRUCTOR' || node.kind === 'FIELD'
  const container = node.kind === 'MODULE' || node.kind === 'PACKAGE'
  const text = labelWidth(label, member ? 6.8 : 7.4)
  // Role chip beside the name: ~5.8px per character at 9.5px, plus padding, border and gap.
  const role = node.role ? node.role.length * 5.8 + 20 : 0
  // Box chrome: padding, layer stripe, kind badge, gaps and the expand chevron (estimated from the box markup).
  const chrome = (member ? 40 : 96) + role
  return {
    width: Math.min(member ? 260 : 320, Math.max(member ? 110 : 140, text + chrome)),
    height: member ? 30 : container ? 52 : 44,
  }
}

/**
 * Views up to this size use one global layered layout with every edge routed around obstacles
 * (`INCLUDE_CHILDREN`). Larger views lay out each container separately: measured on mybatis-3
 * (195 / 395 nodes) that is 2.5–20× more compact and 4–10× faster (M5 notes in docs/05).
 */
export const GLOBAL_LAYOUT_MAX_NODES = 80

/** Builds the compound ELK graph: expanded nodes contain their visible children. */
export function toElkGraph(view: GraphView, direction: LayoutDirection): ElkNode {
  const visible = new Map(view.nodes.map((n) => [n.id, n]))
  const labels = displayLabels(view)
  const global = view.nodes.length <= GLOBAL_LAYOUT_MAX_NODES

  // Visible containment: a node sits inside its parent only when that parent is shown expanded.
  const containerOf = (node: ViewNode): number | 'root' =>
    node.parentId !== null && visible.get(node.parentId)?.expanded ? node.parentId : 'root'
  const children = new Map<number | 'root', ViewNode[]>()
  for (const node of view.nodes) {
    const parent = containerOf(node)
    children.set(parent, [...(children.get(parent) ?? []), node])
  }

  const edges = view.edges.filter((e) => visible.has(e.source) && visible.has(e.target))
  const edgesByContainer = new Map<number | 'root', ElkExtendedEdge[]>()
  const addEdge = (container: number | 'root', edge: ElkExtendedEdge) =>
    edgesByContainer.set(container, [...(edgesByContainer.get(container) ?? []), edge])

  if (global) {
    edges.forEach((e) => addEdge('root', elkEdge(`${e.source}->${e.target}`, e.source, e.target)))
  } else {
    // Each container is laid out on its own; give every level edges between its direct children
    // (rolled up from the real edges) so placement still follows dependencies. Edges between siblings
    // are real and get routes; rolled-up "placement" edges are only used for positioning.
    const chain = (id: number): (number | 'root')[] => {
      const path: (number | 'root')[] = [id]
      let current: number | 'root' = containerOf(visible.get(id)!)
      while (current !== 'root') {
        path.unshift(current)
        current = containerOf(visible.get(current)!)
      }
      path.unshift('root')
      return path
    }
    const seen = new Set<string>()
    for (const e of edges) {
      const a = chain(e.source)
      const b = chain(e.target)
      let i = 0
      while (i < a.length && i < b.length && a[i] === b[i]) i++
      if (i >= a.length || i >= b.length) continue // one endpoint contains the other
      const container = a[i - 1]!
      const from = a[i] as number
      const to = b[i] as number
      const real = from === e.source && to === e.target
      const id = real ? `${e.source}->${e.target}` : `placement:${from}->${to}`
      if (!seen.has(id)) {
        seen.add(id)
        addEdge(container, elkEdge(id, from, to))
      }
    }
  }

  const build = (node: ViewNode): ElkNode => {
    const kids = node.expanded ? (children.get(node.id) ?? []) : []
    if (kids.length === 0) {
      const size = leafSize(node, labels.get(node.id))
      return { id: String(node.id), ...size }
    }
    return {
      id: String(node.id),
      layoutOptions: {
        'elk.padding': `[top=${CONTAINER_HEADER + 8},left=${CONTAINER_PADDING},bottom=${CONTAINER_PADDING},right=${CONTAINER_PADDING}]`,
        'elk.nodeSize.minimum': `(${Math.max(180, labelWidth(labels.get(node.id) ?? node.name) + 90)}, 80)`,
        'elk.nodeSize.constraints': 'MINIMUM_SIZE',
      },
      children: kids.map(build),
      edges: edgesByContainer.get(node.id),
    }
  }

  return {
    id: 'root',
    layoutOptions: {
      'elk.algorithm': 'layered',
      'elk.direction': direction,
      'elk.hierarchyHandling': global ? 'INCLUDE_CHILDREN' : 'SEPARATE_CHILDREN',
      'elk.edgeRouting': 'ORTHOGONAL',
      'elk.layered.mergeEdges': 'true',
      'elk.layered.spacing.nodeNodeBetweenLayers': '56',
      'elk.layered.spacing.edgeNodeBetweenLayers': '20',
      'elk.spacing.nodeNode': '22',
      'elk.layered.nodePlacement.strategy': 'BRANDES_KOEPF',
      'elk.layered.considerModelOrder.strategy': 'NODES_AND_EDGES',
      'elk.separateConnectedComponents': 'true',
      'elk.spacing.componentComponent': '48',
    },
    children: (children.get('root') ?? []).map(build),
    edges: edgesByContainer.get('root') ?? [],
  }
}

function elkEdge(id: string, source: number, target: number): ElkExtendedEdge {
  return { id, sources: [String(source)], targets: [String(target)] }
}

/** Flattens ELK output into parent-first placed nodes (XYFlow requires parents before children). */
export function fromElkGraph(view: GraphView, laidOut: ElkNode): Layout {
  const byId = new Map(view.nodes.map((n) => [String(n.id), n]))
  const labels = displayLabels(view)
  const placed: PlacedNode[] = []
  const walk = (elkNode: ElkNode, parentId: number | null) => {
    const node = byId.get(elkNode.id)
    if (!node) return
    const container = (elkNode.children?.length ?? 0) > 0
    placed.push({
      node,
      label: labels.get(node.id) ?? node.name,
      x: elkNode.x ?? 0,
      y: elkNode.y ?? 0,
      width: elkNode.width ?? leafSize(node).width,
      height: elkNode.height ?? leafSize(node).height,
      parentId,
      container,
    })
    elkNode.children?.forEach((child) => walk(child, node.id))
  }
  laidOut.children?.forEach((child) => walk(child, null))
  return { nodes: placed, edges: view.edges, routes: routesOf(laidOut) }
}

/**
 * Edge sections are relative to the edge's container (`container`, or the node whose `edges` list holds
 * it). Convert them to absolute coordinates so they line up with the nested node positions.
 */
function routesOf(root: ElkNode): Map<string, Point[]> {
  const absolute = new Map<string, Point>([['root', { x: 0, y: 0 }]])
  const holders: { holder: string; edges: ElkExtendedEdge[] }[] = []
  const walk = (node: ElkNode, origin: Point) => {
    if (node.edges?.length) holders.push({ holder: node.id, edges: node.edges })
    for (const child of node.children ?? []) {
      const at = { x: origin.x + (child.x ?? 0), y: origin.y + (child.y ?? 0) }
      absolute.set(child.id, at)
      walk(child, at)
    }
  }
  walk(root, { x: 0, y: 0 })

  const routes = new Map<string, Point[]>()
  for (const { holder, edges } of holders) {
    for (const edge of edges) {
      const section = edge.sections?.[0]
      if (!section || edge.id.startsWith('placement:')) continue
      const containerId = (edge as ElkExtendedEdge & { container?: string }).container ?? holder
      const o = absolute.get(containerId) ?? { x: 0, y: 0 }
      const points = [section.startPoint, ...(section.bendPoints ?? []), section.endPoint].map((p) => ({
        x: p.x + o.x,
        y: p.y + o.y,
      }))
      routes.set(edge.id, points)
    }
  }
  return routes
}

export async function computeLayout(view: GraphView, direction: LayoutDirection): Promise<Layout> {
  const laidOut = await (await elk()).layout(toElkGraph(view, direction))
  return fromElkGraph(view, laidOut)
}
