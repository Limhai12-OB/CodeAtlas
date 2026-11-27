import { Boxes, Folder, Library } from 'lucide-react'
import { cn } from '@/lib/utils'
import { LETTERS } from './kinds'

export function KindBadge({ kind, className }: { kind: string; className?: string }) {
  if (kind === 'MODULE') return <Boxes className={cn('size-4 shrink-0 text-muted-foreground', className)} aria-label="Module" />
  if (kind === 'PACKAGE') return <Folder className={cn('size-4 shrink-0 text-muted-foreground', className)} aria-label="Package" />
  if (kind === 'LIBRARY') return <Library className={cn('size-4 shrink-0 text-muted-foreground', className)} aria-label="Library" />
  const letter = LETTERS[kind] ?? LETTERS.CLASS
  return (
    <span
      aria-label={letter.label}
      className={cn(
        'grid size-[18px] shrink-0 place-items-center rounded-[4px] font-mono text-[10.5px] leading-none font-semibold',
        letter.className,
        className,
      )}
    >
      {letter.glyph}
    </span>
  )
}
