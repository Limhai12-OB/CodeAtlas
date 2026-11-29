import '@xyflow/react/dist/style.css'
import {
  Background,
  BackgroundVariant,
  Controls,
  MiniMap,
  PanOnScrollMode,
  ReactFlow,
  useReactFlow,
  type EdgeMouseHandler,
  type NodeMouseHandler,
} from '@xyflow/react'
import { X } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type MouseEvent as ReactMouseEvent } from 'react'
import type { ViewEdge } from '@/api/graph'
import type { Layout } from '../layout'
import type { EdgeRef, LayoutDirection } from '../state'
import { CanvasActions } from './context'
import type { CanvasNode, CanvasNodeData } from './nodes'
import { cn } from '@/lib/utils'
import { FocusOverlay } from './FocusOverlay'
import { edgeId, highlight, type Hover } from './highlight'
import { describeKinds, EDGE_COLORS } from './edges'
import type { CanvasEdge, RelationEdgeData } from './RelationEdge'
import { edgeTypes, nodeTypeFor, nodeTypes } from './registry'

interface Props {
  layout: Layout
  direction: LayoutDirection
  selectedId: number | null
  selectedEdge: EdgeRef | null
  onSelect: (id: number | null) => void
  onSelectEdge: (edge: EdgeRef) => void
  onToggle: (id: number) => void
  /** Increment to fit the whole graph into view. */
  fitSignal: number
  /** The graph is refitted whenever this key changes (null while a layout is in progress). */
  autoFitKey: string | null
  /** Node to bring into view after the next layout (search "reveal"). */
  focusId: number | null
}

const LABEL_EDGE_LIMIT = 80

/**
 * Node and edge objects per layout, reused while their look is unchanged: XYFlow then re-renders only the boxes
 * and lines a hover actually affects. Keyed weakly by the layout, so replaced layouts are released.
 */
const objectCache = new WeakMap<Layout, { nodes: Map<string, CanvasNode>; edges: Map<string, CanvasEdge> }>()
function cacheFor(layout: Layout) {
  let entry = objectCache.get(layout)
  if (!entry) {
    entry = { nodes: new Map(), edges: new Map() }
    objectCache.set(layout, entry)
  }
  return entry
}
/** Hover intent: ignore the pointer just passing over boxes and lines on its way somewhere else. */
const HOVER_DELAY_MS = 70
const PAN_STEP = 80

export function ExplorerCanvas({
  layout,
  direction,
  selectedId,
  selectedEdge,
  onSelect,
  onSelectEdge,
  onToggle,
  fitSignal,
  autoFitKey,
  focusId,
}: Props) {
  const [hover, setHover] = useState<Hover>(null)
  const [pointer, setPointer] = useState<{ x: number; y: number } | null>(null)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const wrapper = useRef<HTMLDivElement>(null)

  const hoverSoon = useCallback((next: Hover) => {
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setHover(next), HOVER_DELAY_MS)
  }, [])
  useEffect(() => () => clearTimeout(timer.current), [])

  const { focus, roles, related } = useMemo(
    () => highlight(layout, hover, selectedId, selectedEdge),
    [layout, hover, selectedId, selectedEdge],
  )

  const { nodes, edges } = useMemo(() => {
    const { nodes: nodeCache, edges: edgeCache } = cacheFor(layout)

    // z-order: containers (by depth) < edges < leaf nodes, so edges stay visible inside boxes.
    const depth = new Map<number, number>()
    for (const p of layout.nodes) depth.set(p.node.id, p.parentId === null ? 0 : (depth.get(p.parentId) ?? 0) + 1)
    const maxDepth = Math.max(0, ...depth.values())
    const labels = new Map(layout.nodes.map((p) => [p.node.id, p.label]))
    const edgeZ = (maxDepth + 1) * 2

    const flowNodes: CanvasNode[] = layout.nodes.map((p) => {
      const id = String(p.node.id)
      // Dimming is done in CSS (`.ca-has-focus` on the canvas): only boxes whose own state changes re-render.
      const data: CanvasNodeData = {
        node: p.node,
        label: p.label,
        selected: selectedEdge === null && p.node.id === selectedId,
        related: focus !== null && related.has(p.node.id),
        direction,
      }
      const cached = nodeCache.get(id)
      if (
        cached &&
        cached.data.selected === data.selected &&
        cached.data.related === data.related &&
        cached.data.direction === data.direction
      ) {
        return cached
      }
      const next: CanvasNode = {
        id,
        type: nodeTypeFor(p.node, p.container),
        position: { x: p.x, y: p.y },
        parentId: p.parentId === null ? undefined : String(p.parentId),
        width: p.width,
        height: p.height,
        // An open box reacts only on its title bar: its body lets pointers through to the lines and boxes inside.
        style: { width: p.width, height: p.height, pointerEvents: p.container ? 'none' : undefined },
        zIndex: p.container ? (depth.get(p.node.id) ?? 0) * 2 : edgeZ + 1,
        draggable: false,
        connectable: false,
        selectable: true,
        ariaLabel: `${p.node.kind.toLowerCase()} ${p.node.name}`,
        // Open boxes are never dimmed (they frame what is inside them); related ones stay bright.
        className: p.container ? 'ca-container' : data.related ? 'ca-related' : undefined,
        data,
      }
      nodeCache.set(id, next)
      return next
    })

    const flowEdges: CanvasEdge[] = layout.edges.map((e) => {
      const id = edgeId(e.source, e.target)
      const role = roles.get(id) ?? null
      const data: RelationEdgeData = {
        edge: e,
        points: layout.routes.get(id),
        role,
        showLabel: layout.edges.length <= LABEL_EDGE_LIMIT,
      }
      const cached = edgeCache.get(id)
      if (cached?.data && cached.data.role === data.role) return cached
      const next: CanvasEdge = {
        id,
        source: String(e.source),
        target: String(e.target),
        type: 'relation',
        // Related lines are drawn above the rest so they stay traceable through a busy area.
        zIndex: edgeZ,
        ariaLabel: `${labels.get(e.source) ?? e.source} depends on ${labels.get(e.target) ?? e.target}: ${describeKinds(e.kinds)}`,
        data,
      }
      edgeCache.set(id, next)
      return next
    })
    return { nodes: flowNodes, edges: flowEdges }
  }, [layout, selectedId, selectedEdge, focus, roles, related, direction])

  const onNodeClick: NodeMouseHandler<CanvasNode> = (_, node) => onSelect(Number(node.id))
  const onNodeDoubleClick: NodeMouseHandler<CanvasNode> = (_, node) => {
    if (node.data.node.childCount > 0) onToggle(Number(node.id))
  }
  const onEdgeClick: EdgeMouseHandler<CanvasEdge> = (_, edge) => {
    if (edge.data) onSelectEdge({ source: edge.data.edge.source, target: edge.data.edge.target })
  }
  const track = (event: ReactMouseEvent) => {
    const box = wrapper.current?.getBoundingClientRect()
    if (box) setPointer({ x: event.clientX - box.left, y: event.clientY - box.top })
  }

  const actions = useMemo(
    () => ({ toggle: onToggle, selectEdge: (source: number, target: number) => onSelectEdge({ source, target }) }),
    [onToggle, onSelectEdge],
  )

  const keyboardPan = useKeyboardPan()
  const hoveredEdge =
    hover?.kind === 'edge' ? layout.edges.find((e) => e.source === hover.source && e.target === hover.target) : undefined
  const labelOf = (id: number) => layout.nodes.find((n) => n.node.id === id)?.label ?? String(id)

  return (
    <CanvasActions.Provider value={actions}>
      {/* Focusable so the arrow keys can move the map (see useKeyboardPan). */}
      <div
        ref={wrapper}
        tabIndex={0}
        aria-label="Architecture map: arrow keys move, plus and minus zoom, 0 fits everything"
        className={cn(
          'relative h-full w-full outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset',
          focus !== null && 'ca-has-focus',
        )}
        onKeyDown={keyboardPan}
        // Leaving the canvas ends any hover at once (a fast exit can skip the box's own leave event).
        onMouseLeave={() => {
          clearTimeout(timer.current)
          setHover(null)
        }}
      >
        <ReactFlow
          nodes={nodes}
          edges={edges}
          nodeTypes={nodeTypes}
          edgeTypes={edgeTypes}
          onNodeClick={onNodeClick}
          onNodeDoubleClick={onNodeDoubleClick}
          onNodeMouseEnter={(_, node) => hoverSoon({ kind: 'node', id: Number(node.id) })}
          onNodeMouseLeave={() => hoverSoon(null)}
          onEdgeClick={onEdgeClick}
          onEdgeMouseEnter={(event, edge) => {
            track(event)
            if (edge.data) hoverSoon({ kind: 'edge', source: edge.data.edge.source, target: edge.data.edge.target })
          }}
          onEdgeMouseMove={(event) => track(event)}
          onEdgeMouseLeave={() => hoverSoon(null)}
          onPaneClick={() => onSelect(null)}
          nodesDraggable={false}
          nodesConnectable={false}
          // Two-finger scroll (or the wheel) moves the map in every direction; pinch or ⌘/Ctrl + scroll zooms.
          panOnScroll
          panOnScrollMode={PanOnScrollMode.Free}
          zoomOnScroll={false}
          zoomOnPinch
          zoomActivationKeyCode={['Meta', 'Control']}
          zoomOnDoubleClick={false}
          // Stacking is managed here (boxes < lines < leaves); selection must not lift an open box over its contents.
          elevateNodesOnSelect={false}
          elevateEdgesOnSelect={false}
          minZoom={0.02}
          maxZoom={2}
          onlyRenderVisibleElements
          fitView
          fitViewOptions={{ padding: 0.15, maxZoom: 1.1 }}
          aria-label="Architecture graph"
        >
          <Viewport fitSignal={fitSignal} autoFitKey={autoFitKey} focusId={focusId} layout={layout} />
          <FocusOverlay layout={layout} roles={roles} direction={direction} />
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
        {hoveredEdge && pointer && (
          <EdgeCard edge={hoveredEdge} from={labelOf(hoveredEdge.source)} to={labelOf(hoveredEdge.target)} at={pointer} />
        )}
        <Legend focus={focus?.kind ?? null} />
      </div>
    </CanvasActions.Provider>
  )
}

/** Summary of a hovered line, next to the pointer. */
function EdgeCard({ edge, from, to, at }: { edge: ViewEdge; from: string; to: string; at: { x: number; y: number } }) {
  const parts = [
    edge.resolved && `${edge.resolved} resolved`,
    edge.inferred && `${edge.inferred} inferred`,
    edge.external && `${edge.external} to libraries`,
  ].filter(Boolean)
  return (
    <div
      role="tooltip"
      className="pointer-events-none absolute z-20 max-w-80 rounded-md border bg-popover px-2.5 py-2 text-[12px] text-popover-foreground shadow-md"
      style={{ left: at.x + 14, top: at.y + 14 }}
    >
      <p className="font-medium">
        <span className="font-mono">{from}</span> <span className="text-muted-foreground">→</span>{' '}
        <span className="font-mono">{to}</span>
      </p>
      <p className="mt-0.5">{describeKinds(edge.kinds)}</p>
      <p className="mt-0.5 text-muted-foreground">
        {parts.join(' · ')} · {edge.occurrences} place{edge.occurrences === 1 ? '' : 's'} in the code
      </p>
      <p className="mt-1 text-[11px] text-muted-foreground">Click the line to see the code</p>
    </div>
  )
}

const HINT_KEY = 'codeatlas.explorer.hint.dismissed'

/** Line legend, plus a one-time hint on how to move around (dismissed for good). */
function Legend({ focus }: { focus: 'node' | 'edge' | null }) {
  const [hint, setHint] = useState(() => localStorage.getItem(HINT_KEY) !== '1')
  return (
    <div className="pointer-events-none absolute inset-x-0 top-2 z-10 flex justify-center px-40">
      <div className="pointer-events-auto flex flex-wrap items-center justify-center gap-x-3 gap-y-1 rounded-full border bg-card/90 px-3 py-1 text-[11px] text-muted-foreground shadow-xs backdrop-blur">
        {focus === 'node' ? (
          <>
            <Swatch color={EDGE_COLORS.out} label="depends on" />
            <Swatch color={EDGE_COLORS.in} label="used by" />
          </>
        ) : (
          <Swatch color={EDGE_COLORS.idle} label="depends on (arrow = direction)" />
        )}
        <Swatch color={EDGE_COLORS.idle} label="inferred" dashed />
        {hint && (
          <>
            <span className="hidden h-3 w-px bg-border md:inline-block" aria-hidden="true" />
            <span>Scroll to move · pinch or ⌘/Ctrl + scroll to zoom · hover a box or line to trace it</span>
            <button
              type="button"
              aria-label="Hide navigation hint"
              className="rounded p-0.5 hover:bg-accent hover:text-foreground"
              onClick={() => {
                localStorage.setItem(HINT_KEY, '1')
                setHint(false)
              }}
            >
              <X className="size-3" />
            </button>
          </>
        )}
      </div>
    </div>
  )
}

function Swatch({ color, label, dashed }: { color: string; label: string; dashed?: boolean }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <svg width="18" height="6" aria-hidden="true">
        <line x1="0" y1="3" x2="18" y2="3" stroke={color} strokeWidth="2" strokeDasharray={dashed ? '4 3' : undefined} />
      </svg>
      {label}
    </span>
  )
}

/**
 * Arrow keys move the map (Shift: faster), + and − zoom, 0 fits everything. Active when the canvas has focus.
 * Steps are instant: an animated step would be interrupted by the next key press (or key repeat) and restart
 * from wherever the animation had got to, so holding a key would barely move.
 */
function useKeyboardPan() {
  const flow = useReactFlow()
  return useCallback(
    (event: KeyboardEvent<HTMLDivElement>) => {
      const target = event.target as HTMLElement
      if (target.closest('input, textarea, select, [contenteditable="true"]')) return
      const step = event.shiftKey ? PAN_STEP * 3 : PAN_STEP
      const moves: Record<string, [number, number]> = {
        ArrowLeft: [step, 0],
        ArrowRight: [-step, 0],
        ArrowUp: [0, step],
        ArrowDown: [0, -step],
      }
      const move = moves[event.key]
      if (move) {
        event.preventDefault()
        const { x, y, zoom } = flow.getViewport()
        void flow.setViewport({ x: x + move[0], y: y + move[1], zoom })
      } else if (event.key === '+' || event.key === '=') {
        event.preventDefault()
        void flow.zoomIn()
      } else if (event.key === '-') {
        event.preventDefault()
        void flow.zoomOut()
      } else if (event.key === '0') {
        event.preventDefault()
        void flow.fitView({ padding: 0.15, maxZoom: 1.1, duration: 250 })
      }
    },
    [flow],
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

