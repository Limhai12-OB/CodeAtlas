import { memo, useMemo } from 'react'
import type { DependencyCell, DependencyUnit } from '@/api/architecture'
import { edgeKindLabel } from '@/lib/architecture'
import { cn } from '@/lib/utils'
import { cellIntensity } from './labels'

export const CELL = 24
const LABEL_WIDTH = 220

interface Props {
  units: DependencyUnit[]
  cells: DependencyCell[]
  labels: Map<number, string>
  selected: { source: number; target: number } | null
  highlighted: Set<number>
  onSelect: (cell: DependencyCell) => void
}

/**
 * Design structure matrix: row unit depends on column unit. Units come dependencies-first, so ordinary
 * dependencies sit below the diagonal; marks above it belong to cycles (shown in red).
 * Only non-empty cells are rendered (≤ number of unit pairs that actually depend on each other).
 */
export const DependencyMatrix = memo(function DependencyMatrix({ units, cells, labels, selected, highlighted, onSelect }: Props) {
  const index = useMemo(() => new Map(units.map((u, i) => [u.id, i])), [units])
  const max = useMemo(() => Math.max(1, ...cells.map((c) => c.relationships)), [cells])
  const size = units.length * CELL

  return (
    <div className="relative" style={{ width: LABEL_WIDTH + size + 1, height: CELL + size + 1 }}>
      {/* Column header: numbers matching the rows */}
      <div className="sticky top-0 z-20 flex bg-background" style={{ height: CELL, paddingLeft: LABEL_WIDTH }} aria-hidden="true">
        {units.map((u, i) => (
          <div
            key={u.id}
            title={labels.get(u.id)}
            className={cn(
              'grid shrink-0 place-items-center border-b text-[10px] text-muted-foreground tabular-nums',
              highlighted.has(u.id) && 'font-semibold text-foreground',
            )}
            style={{ width: CELL }}
          >
            {i + 1}
          </div>
        ))}
      </div>
      {/* Row labels */}
      <div className="sticky left-0 z-10 bg-background" style={{ width: LABEL_WIDTH }}>
        {units.map((u, i) => (
          <div
            key={u.id}
            className={cn(
              'flex items-center gap-2 border-r pr-2 text-[12px]',
              highlighted.has(u.id) && 'bg-accent font-medium',
            )}
            style={{ height: CELL }}
          >
            <span className="w-7 shrink-0 text-right text-[10px] text-muted-foreground tabular-nums">{i + 1}</span>
            <span className="truncate" title={u.qualifiedName ?? u.name}>
              {labels.get(u.id)}
            </span>
            {u.cycle >= 0 && <span className="ml-auto size-1.5 shrink-0 rounded-full bg-rose-500" aria-label="in a cycle" />}
          </div>
        ))}
      </div>
      {/* Grid */}
      <div
        className="absolute"
        style={{
          left: LABEL_WIDTH,
          top: CELL,
          width: size,
          height: size,
          backgroundImage:
            'linear-gradient(to right, var(--border) 1px, transparent 1px), linear-gradient(to bottom, var(--border) 1px, transparent 1px)',
          backgroundSize: `${CELL}px ${CELL}px`,
        }}
        role="grid"
        aria-label="Dependency matrix"
        aria-rowcount={units.length}
        aria-colcount={units.length}
      >
        {units.map((u, i) => (
          <div
            key={u.id}
            className="absolute bg-foreground/10"
            style={{ left: i * CELL, top: i * CELL, width: CELL, height: CELL }}
            aria-hidden="true"
          />
        ))}
        {cells.map((c) => {
          const row = index.get(c.source)
          const col = index.get(c.target)
          if (row === undefined || col === undefined) return null
          const isSelected = selected?.source === c.source && selected.target === c.target
          const from = labels.get(c.source)
          const to = labels.get(c.target)
          const kinds = Object.entries(c.kinds)
            .map(([k, n]) => `${edgeKindLabel(k)} ${n}`)
            .join(', ')
          return (
            <button
              key={`${c.source}-${c.target}`}
              type="button"
              onClick={() => onSelect(c)}
              aria-label={`${from} depends on ${to}: ${c.relationships} relationships${c.inCycle ? ', part of a cycle' : ''}`}
              aria-pressed={isSelected}
              title={`${from} → ${to}\n${c.relationships} relationships (${kinds})${c.inCycle ? '\nPart of a cycle' : ''}`}
              className={cn(
                'absolute grid place-items-center text-[9.5px] font-medium tabular-nums focus-visible:z-10 focus-visible:outline-2 focus-visible:outline-ring',
                isSelected && 'z-10 outline-2 outline-primary',
              )}
              style={{
                left: col * CELL + 1,
                top: row * CELL + 1,
                width: CELL - 1,
                height: CELL - 1,
                backgroundColor: c.inCycle
                  ? `color-mix(in oklab, var(--color-rose-500) ${Math.round(cellIntensity(c.relationships, max) * 100)}%, transparent)`
                  : `color-mix(in oklab, var(--primary) ${Math.round(cellIntensity(c.relationships, max) * 100)}%, transparent)`,
                color: cellIntensity(c.relationships, max) > 0.55 ? 'var(--primary-foreground)' : 'var(--foreground)',
              }}
            >
              {c.relationships > 999 ? '1k+' : c.relationships}
            </button>
          )
        })}
      </div>
    </div>
  )
})
