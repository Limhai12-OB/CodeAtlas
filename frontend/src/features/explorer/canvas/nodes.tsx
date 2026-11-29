import { Handle, Position, type Node, type NodeProps } from '@xyflow/react'
import { ChevronDown, ChevronRight } from 'lucide-react'
import { memo, useContext, type MouseEvent } from 'react'
import type { ViewNode } from '@/api/graph'
import { LAYERS, roleLabel } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { CONTAINER_HEADER } from '../layout'
import type { LayoutDirection } from '../state'
import { CanvasActions } from './context'
import { KindBadge } from './KindBadge'
import { kindLabel } from './kinds'

export interface CanvasNodeData extends Record<string, unknown> {
  node: ViewNode
  label: string
  selected: boolean
  /** Connected to the hovered/selected node or an endpoint of the focused line. */
  related: boolean
  direction: LayoutDirection
}

export type CanvasNode = Node<CanvasNodeData>


function Handles({ direction }: { direction: LayoutDirection }) {
  const [target, source] = direction === 'RIGHT' ? [Position.Left, Position.Right] : [Position.Top, Position.Bottom]
  return (
    <>
      <Handle type="target" position={target} isConnectable={false} className="!size-1 !min-h-0 !min-w-0 !border-0 !bg-transparent" />
      <Handle type="source" position={source} isConnectable={false} className="!size-1 !min-h-0 !min-w-0 !border-0 !bg-transparent" />
    </>
  )
}

function ExpandButton({ node }: { node: ViewNode }) {
  const { toggle } = useContext(CanvasActions)
  if (node.childCount === 0) return null
  const label = node.expanded ? `Collapse ${node.name}` : `Expand ${node.name}`
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      onClick={(e: MouseEvent) => {
        e.stopPropagation()
        toggle(node.id)
      }}
      className="nodrag nopan grid size-5 shrink-0 place-items-center rounded text-muted-foreground hover:bg-accent hover:text-foreground"
    >
      {node.expanded ? <ChevronDown className="size-3.5" /> : <ChevronRight className="size-3.5" />}
    </button>
  )
}

/** Spring role as a quiet text chip; the layer is a coloured left stripe on the box. */
function RoleChip({ role }: { role: string | null }) {
  if (!role) return null
  return (
    <span className="shrink-0 rounded border px-1 text-[9.5px] leading-4 text-muted-foreground">{roleLabel(role).toLowerCase()}</span>
  )
}

const layerStripe = (layer: string | null) => (layer && LAYERS[layer] ? cn('border-l-[3px]', LAYERS[layer].stripe) : '')

/** Box frame: selection ring, related ring, hover ring. Dimming is CSS (`.ca-has-focus` on the canvas). */
const frame = (selected: boolean, related = false) =>
  cn(
    'h-full w-full cursor-pointer transition-[opacity,box-shadow] duration-150',
    selected
      ? 'ring-2 ring-primary ring-offset-1 ring-offset-background'
      : related
        ? 'ring-1 ring-primary/50'
        : 'hover:ring-1 hover:ring-foreground/25',
  )

/** Expanded module or package: a labelled box around its children. Types expanded to members use it too. */
export const ContainerNode = memo(function ContainerNode({ data }: NodeProps<CanvasNode>) {
  const { node, label, selected, related, direction } = data
  const isType = node.kind !== 'MODULE' && node.kind !== 'PACKAGE'
  return (
    <div
      className={cn(
        frame(selected, related),
        'rounded-lg border',
        node.kind === 'MODULE' ? 'border-foreground/15 bg-foreground/[0.025]' : 'border-dashed border-foreground/15 bg-card/40',
        isType && 'border-solid bg-card/70',
        isType && layerStripe(node.layer),
      )}
    >
      <Handles direction={direction} />
      <div className="pointer-events-auto flex items-center gap-1.5 px-2.5" style={{ height: CONTAINER_HEADER }}>
        <ExpandButton node={node} />
        <KindBadge kind={node.kind} />
        <span className="truncate text-[12.5px] font-medium" title={node.qualifiedName ?? node.name}>
          {label}
        </span>
        <span className="ml-auto shrink-0 text-[10.5px] text-muted-foreground">
          {node.role ? roleLabel(node.role) : kindLabel(node.kind)}
        </span>
      </div>
    </div>
  )
})

/** Collapsed module/package/type, or a library group. */
export const BoxNode = memo(function BoxNode({ data }: NodeProps<CanvasNode>) {
  const { node, label, selected, related, direction } = data
  const library = node.kind === 'LIBRARY'
  const container = node.kind === 'MODULE' || node.kind === 'PACKAGE'
  return (
    <div
      className={cn(
        frame(selected, related),
        'flex flex-col justify-center rounded-md border bg-card px-2.5 shadow-xs',
        library && 'border-dashed bg-transparent shadow-none',
        container && 'bg-card/80',
        layerStripe(node.layer),
      )}
    >
      <Handles direction={direction} />
      <div className="flex min-w-0 items-center gap-2">
        <KindBadge kind={node.kind} />
        <span
          className={cn('truncate text-[13px] font-medium', library && 'font-normal text-muted-foreground')}
          title={node.qualifiedName ?? node.name}
        >
          {label}
        </span>
        <RoleChip role={node.role} />
        {node.test && <span className="shrink-0 rounded border px-1 text-[9.5px] text-muted-foreground">test</span>}
        <span className="ml-auto" />
        {!library && <ExpandButton node={node} />}
      </div>
      {(container || library) && (
        <span className="mt-0.5 pl-6 text-[10.5px] text-muted-foreground">
          {node.childCount} {library ? 'types used' : node.childCount === 1 ? 'item' : 'items'}
        </span>
      )}
    </div>
  )
})

/** Method, constructor or field inside an expanded type. */
export const MemberNode = memo(function MemberNode({ data }: NodeProps<CanvasNode>) {
  const { node, selected, related, direction } = data
  return (
    <div className={cn(frame(selected, related), 'flex items-center gap-1.5 rounded border bg-background px-2')}>
      <Handles direction={direction} />
      <KindBadge kind={node.kind} className="size-4 text-[10px]" />
      <span className="truncate font-mono text-[11.5px]" title={node.qualifiedName ?? node.name}>
        {node.name}
        {node.kind !== 'FIELD' && <span className="text-muted-foreground">()</span>}
      </span>
    </div>
  )
})
