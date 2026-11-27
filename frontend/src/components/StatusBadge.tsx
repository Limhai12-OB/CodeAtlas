import type { SnapshotStatus } from '@/api/analyses'
import { cn } from '@/lib/utils'

const styles: Record<SnapshotStatus, { label: string; dot: string; text: string }> = {
  QUEUED: { label: 'Queued', dot: 'bg-muted-foreground', text: 'text-muted-foreground' },
  RUNNING: { label: 'Running', dot: 'bg-primary animate-pulse', text: 'text-primary' },
  COMPLETED: { label: 'Completed', dot: 'bg-emerald-500', text: 'text-emerald-600 dark:text-emerald-400' },
  FAILED: { label: 'Failed', dot: 'bg-destructive', text: 'text-destructive' },
  CANCELLED: { label: 'Cancelled', dot: 'bg-muted-foreground/60', text: 'text-muted-foreground' },
}

/** Compact status pill: colour carries meaning, the label keeps it accessible. */
export function StatusBadge({ status, className }: { status: SnapshotStatus | string; className?: string }) {
  const s = styles[status as SnapshotStatus] ?? styles.QUEUED
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-[11px] font-medium',
        s.text,
        className,
      )}
    >
      <span className={cn('size-1.5 rounded-full', s.dot)} aria-hidden="true" />
      {s.label}
    </span>
  )
}
