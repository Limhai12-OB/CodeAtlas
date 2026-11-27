import '@xyflow/react/dist/style.css'
import {
  Background,
  BackgroundVariant,
  Controls,
  MiniMap,
  ReactFlow,
  useReactFlow,
  type NodeMouseHandler,
} from '@xyflow/react'
import { useEffect, useMemo, useRef } from 'react'
import type { Layout } from '../layout'
import type { LayoutDirection } from '../state'
import { CanvasActions } from './context'
import type { CanvasNode } from './nodes'
import { edgeTypes, nodeTypeFor, nodeTypes } from './registry'
import type { CanvasEdge } from './RelationEdge'

interface Props {
  layout: Layout
  direction: LayoutDirection
  selectedId: number | null
  onSelect: (id: number | null) => void
  onToggle: (id: number) => void
  /** Increment to fit the whole graph into view. */
  fitSignal: number
  /** The graph is refitted whenever this key changes (null while a layout is in progress). */
  autoFitKey: string | null
  /** Node to bring into view after the next layout (search "reveal"). */
  focusId: number | null
}

const LABEL_EDGE_LIMIT = 80

export function ExplorerCanvas({ layout, direction, selectedId, onSelect, onToggle, fitSignal, autoFitKey, focusId }: Props) {
  // Highlight the selection's neighbourhood and dim the rest.
  const neighbourhood = useMemo(() => {
    if (selectedId === null) return null
    const nodes = new Set<number>([selectedId])
    const edges = new Set<string>()
    for (const e of layout.edges) {
      if (e.source === selectedId || e.target === selectedId) {
        nodes.add(e.source)
        nodes.add(e.target)
        edges.add(`${e.source}->${e.target}`)
      }
    }
    return { nodes, edges }
  }, [layout.edges, selectedId])

  const { nodes, edges } = useMemo(() => {
    // z-order: containers (by depth) < edges < leaf nodes, so edges stay visible inside boxes.
    const depth = new Map<number, number>()
    for (const p of layout.nodes) depth.set(p.node.id, p.parentId === null ? 0 : (depth.get(p.parentId) ?? 0) + 1)
    const maxDepth = Math.max(0, ...depth.values())
    const edgeZ = (maxDepth + 1) * 2

    const flowNodes: CanvasNode[] = layout.nodes.map((p) => ({
      id: String(p.node.id),
      type: nodeTypeFor(p.node, p.container),
      position: { x: p.x, y: p.y },
      parentId: p.parentId === null ? undefined : String(p.parentId),
      width: p.width,
      height: p.height,
      style: { width: p.width, height: p.height },
      zIndex: p.container ? (depth.get(p.node.id) ?? 0) * 2 : edgeZ + 1,
      draggable: false,
      connectable: false,
      selectable: true,
      ariaLabel: `${p.node.kind.toLowerCase()} ${p.node.name}`,
      data: {
        node: p.node,
        label: p.label,
        selected: p.node.id === selectedId,
        dimmed: neighbourhood !== null && !neighbourhood.nodes.has(p.node.id),
        direction,
      },
    }))
    const flowEdges: CanvasEdge[] = layout.edges.map((e) => {
      const id = `${e.source}->${e.target}`
      const highlighted = neighbourhood?.edges.has(id) ?? false
      return {
        id,
        source: String(e.source),
        target: String(e.target),
        type: 'relation',
        zIndex: edgeZ,
        data: {
          edge: e,
          points: layout.routes.get(id),
          highlighted,
          dimmed: neighbourhood !== null && !highlighted,
          showLabel: layout.edges.length <= LABEL_EDGE_LIMIT,
        },
      }
    })
    return { nodes: flowNodes, edges: flowEdges }
  }, [layout, selectedId, neighbourhood, direction])

  const onNodeClick: NodeMouseHandler<CanvasNode> = (_, node) => onSelect(Number(node.id))
  const onNodeDoubleClick: NodeMouseHandler<CanvasNode> = (_, node) => {
    if (node.data.node.childCount > 0) onToggle(Number(node.id))
  }
  const actions = useMemo(() => ({ toggle: onToggle }), [onToggle])

  return (
    <CanvasActions.Provider value={actions}>
      <ReactFlow
        nodes={nodes}
        edges={edges}
        nodeTypes={nodeTypes}
        edgeTypes={edgeTypes}
        onNodeClick={onNodeClick}
        onNodeDoubleClick={onNodeDoubleClick}
        onPaneClick={() => onSelect(null)}
        nodesDraggable={false}
        nodesConnectable={false}
        zoomOnDoubleClick={false}
        minZoom={0.02}
        maxZoom={2}
        onlyRenderVisibleElements
        fitView
        fitViewOptions={{ padding: 0.15, maxZoom: 1.1 }}
        aria-label="Architecture graph"
      >
        <Viewport fitSignal={fitSignal} autoFitKey={autoFitKey} focusId={focusId} layout={layout} />
        <Background variant={BackgroundVariant.Dots} gap={22} size={1} color="var(--border)" />
        <Controls showInteractive={false} position="bottom-left" />
        <MiniMap
          pannable
          zoomable
          position="bottom-right"
          nodeColor={(n) => ((n as CanvasNode).type === 'container' ? 'transparent' : 'var(--muted-foreground)')}
          nodeStrokeColor="var(--border)"
          maskColor="color-mix(in oklch, var(--background) 70%, transparent)"
          style={{ background: 'var(--card)', border: '1px solid var(--border)' }}
        />
      </ReactFlow>
    </CanvasActions.Provider>
  )
}

/** Imperative viewport moves: fit on request, centre on a revealed node once it is laid out. */
function Viewport({
  fitSignal,
  autoFitKey,
  focusId,
  layout,
}: {
  fitSignal: number
  autoFitKey: string | null
  focusId: number | null
  layout: Layout
}) {
  const flow = useReactFlow()
  const lastFit = useRef(fitSignal)
  const lastAutoFit = useRef<string | null>(null)
  useEffect(() => {
    if (fitSignal !== lastFit.current) {
      lastFit.current = fitSignal
      void flow.fitView({ padding: 0.15, maxZoom: 1.1, duration: 300 })
    }
  }, [fitSignal, flow])
  useEffect(() => {
    if (autoFitKey !== null && autoFitKey !== lastAutoFit.current) {
      lastAutoFit.current = autoFitKey
      void flow.fitView({ padding: 0.15, maxZoom: 1.1, duration: 200 })
    }
  }, [autoFitKey, layout, flow])
  useEffect(() => {
    if (focusId === null || !layout.nodes.some((n) => n.node.id === focusId)) return
    const node = flow.getInternalNode(String(focusId))
    if (!node) return
    const { x, y } = node.internals.positionAbsolute
    void flow.setCenter(x + (node.measured.width ?? 0) / 2, y + (node.measured.height ?? 0) / 2, {
      zoom: Math.max(flow.getZoom(), 0.9),
      duration: 400,
    })
  }, [focusId, layout, flow])
  return null
}
