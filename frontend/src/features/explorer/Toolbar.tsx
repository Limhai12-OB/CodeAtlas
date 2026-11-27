import { AlertTriangle, ArrowDown, ArrowRight, Filter, Maximize2, RotateCcw, Search } from 'lucide-react'
import type { EdgeKind, GraphView } from '@/api/graph'
import type { SnapshotView } from '@/api/analyses'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Label } from '@/components/ui/label'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { formatCount, formatDateTime, shortSha } from '@/lib/format'
import { ALL_EDGE_KINDS, DEFAULT_EDGE_KINDS, type ExplorerParams } from './state'

const KIND_LABELS: Record<EdgeKind, string> = {
  CALLS: 'Calls',
  REFERENCES: 'References',
  EXTENDS: 'Extends',
  IMPLEMENTS: 'Implements',
  IMPORTS: 'Imports',
}

interface Props {
  params: ExplorerParams
  onChange: (patch: Partial<ExplorerParams>) => void
  snapshots: SnapshotView[]
  snapshotId: string
  view: GraphView | undefined
  layouting: boolean
  onSearch: () => void
  onFit: () => void
  onReset: () => void
}

function snapshotLabel(s: SnapshotView) {
  const origin = s.commitSha ? `${s.ref ?? 'commit'} @ ${shortSha(s.commitSha)}` : (s.sourceLabel ?? 'snapshot')
  return `${origin} · ${formatDateTime(s.finishedAt ?? s.createdAt)}`
}

function IconButton({ label, onClick, children }: { label: string; onClick: () => void; children: React.ReactNode }) {
  return (
    <Tooltip>
      <TooltipTrigger asChild>
        <Button variant="ghost" size="icon" className="size-8" onClick={onClick} aria-label={label}>
          {children}
        </Button>
      </TooltipTrigger>
      <TooltipContent>{label}</TooltipContent>
    </Tooltip>
  )
}

export function Toolbar({ params, onChange, snapshots, snapshotId, view, layouting, onSearch, onFit, onReset }: Props) {
  const filtersChanged =
    params.tests || params.libs || params.edges.length !== DEFAULT_EDGE_KINDS.length ||
    params.edges.some((k) => !DEFAULT_EDGE_KINDS.includes(k))

  return (
    <div className="flex h-11 shrink-0 items-center gap-1.5 border-b px-3">
      <Button variant="outline" size="sm" className="h-8 w-56 justify-start text-muted-foreground" onClick={onSearch}>
        <Search /> Find symbol…
        <kbd className="ml-auto font-mono text-[10px]">⌘K</kbd>
      </Button>

      <Popover>
        <PopoverTrigger asChild>
          <Button variant="ghost" size="sm" className="h-8">
            <Filter /> Filters
            {filtersChanged && <span className="size-1.5 rounded-full bg-primary" aria-label="custom filters" />}
          </Button>
        </PopoverTrigger>
        <PopoverContent align="start" className="w-64 text-[13px]">
          <p className="mb-2 text-xs font-medium text-muted-foreground">Relationships</p>
          <div className="flex flex-col gap-2">
            {ALL_EDGE_KINDS.map((kind) => {
              const checked = params.edges.includes(kind)
              return (
                <Label key={kind} className="flex items-center gap-2 font-normal">
                  <Checkbox
                    checked={checked}
                    onCheckedChange={(v) =>
                      onChange({ edges: v ? [...params.edges, kind] : params.edges.filter((k) => k !== kind) })
                    }
                  />
                  {KIND_LABELS[kind]}
                </Label>
              )
            })}
          </div>
          <p className="mt-4 mb-2 text-xs font-medium text-muted-foreground">Show</p>
          <div className="flex flex-col gap-2">
            <Label className="flex items-center gap-2 font-normal">
              <Checkbox checked={params.tests} onCheckedChange={(v) => onChange({ tests: v === true })} />
              Test code
            </Label>
            <Label className="flex items-center gap-2 font-normal">
              <Checkbox checked={params.libs} onCheckedChange={(v) => onChange({ libs: v === true })} />
              Libraries (grouped)
            </Label>
          </div>
          {filtersChanged && (
            <Button
              variant="ghost"
              size="sm"
              className="mt-3 h-7 px-2 text-xs"
              onClick={() => onChange({ edges: DEFAULT_EDGE_KINDS, tests: false, libs: false })}
            >
              Reset filters
            </Button>
          )}
        </PopoverContent>
      </Popover>

      <div role="radiogroup" aria-label="Layout direction" className="ml-1 inline-flex rounded-md border p-0.5">
        {(['RIGHT', 'DOWN'] as const).map((dir) => (
          <Tooltip key={dir}>
            <TooltipTrigger asChild>
              <button
                type="button"
                role="radio"
                aria-checked={params.dir === dir}
                aria-label={dir === 'RIGHT' ? 'Left to right' : 'Top to bottom'}
                onClick={() => onChange({ dir })}
                className={`grid size-6 place-items-center rounded ${params.dir === dir ? 'bg-accent text-foreground' : 'text-muted-foreground hover:text-foreground'}`}
              >
                {dir === 'RIGHT' ? <ArrowRight className="size-3.5" /> : <ArrowDown className="size-3.5" />}
              </button>
            </TooltipTrigger>
            <TooltipContent>{dir === 'RIGHT' ? 'Left to right' : 'Top to bottom'}</TooltipContent>
          </Tooltip>
        ))}
      </div>
      <IconButton label="Fit to screen" onClick={onFit}>
        <Maximize2 className="size-4" />
      </IconButton>
      <IconButton label="Collapse all" onClick={onReset}>
        <RotateCcw className="size-4" />
      </IconButton>

      <div className="ml-auto flex min-w-0 items-center gap-3">
        {view?.truncated && (
          <span className="flex items-center gap-1 text-xs text-amber-600 dark:text-amber-400">
            <AlertTriangle className="size-3.5" aria-hidden="true" />
            Showing {formatCount(view.nodes.length)} of {formatCount(view.candidates)} nodes. Collapse something to see the rest.
          </span>
        )}
        {view?.edgesTruncated && !view.truncated && (
          <span className="flex items-center gap-1 text-xs text-amber-600 dark:text-amber-400">
            <AlertTriangle className="size-3.5" aria-hidden="true" />
            Strongest {formatCount(view.edges.length)} of {formatCount(view.edgeCandidates)} relationships shown
          </span>
        )}
        {view && (
          <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
            {layouting ? 'Laying out…' : `${formatCount(view.nodes.length)} nodes · ${formatCount(view.edges.length)} links`}
          </span>
        )}
        {snapshots.length > 1 ? (
          <select
            aria-label="Snapshot"
            value={snapshotId}
            onChange={(e) => onChange({ snapshot: e.target.value, node: null })}
            className="h-8 max-w-64 truncate rounded-md border bg-background px-2 font-mono text-[11px]"
          >
            {snapshots.map((s) => (
              <option key={s.id} value={s.id}>
                {snapshotLabel(s)}
              </option>
            ))}
          </select>
        ) : (
          snapshots[0] && <span className="truncate font-mono text-[11px] text-muted-foreground">{snapshotLabel(snapshots[0])}</span>
        )}
      </div>
    </div>
  )
}
