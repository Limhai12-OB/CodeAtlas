import { Check, Loader2 } from 'lucide-react'
import type { SnapshotView } from '@/api/analyses'
import { Progress } from '@/components/ui/progress'
import { formatBytes } from '@/lib/format'
import { cn } from '@/lib/utils'
import { stageLabel } from './runs'

/** Stage stepper + current-stage progress for a queued or running analysis. */
export function RunProgress({ snapshot }: { snapshot: SnapshotView }) {
  const { stages, progress, status } = snapshot
  const currentIndex = progress.stage ? stages.indexOf(progress.stage) : -1
  const determinate = progress.total > 0
  const percent = determinate ? Math.min(100, (progress.done / progress.total) * 100) : null

  return (
    <div className="flex flex-col gap-4">
      <ol className="flex flex-col gap-2" aria-label="Analysis stages">
        {stages.map((stage, i) => {
          const done = currentIndex > i
          const current = currentIndex === i
          return (
            <li key={stage} className="flex items-center gap-2.5 text-[13px]" aria-current={current ? 'step' : undefined}>
              <span
                className={cn(
                  'grid size-5 place-items-center rounded-full border text-[10px]',
                  done && 'border-primary/40 bg-primary/15 text-primary',
                  current && 'border-primary text-primary',
                )}
              >
                {done ? (
                  <Check className="size-3" aria-hidden="true" />
                ) : current ? (
                  <Loader2 className="size-3 animate-spin" aria-hidden="true" />
                ) : (
                  i + 1
                )}
              </span>
              <span className={cn(!done && !current && 'text-muted-foreground', current && 'font-medium')}>
                {stageLabel(stage)}
              </span>
            </li>
          )
        })}
      </ol>

      <div className="flex flex-col gap-1.5">
        {status === 'QUEUED' ? (
          <p className="text-[13px] text-muted-foreground">Waiting for a worker…</p>
        ) : (
          <>
            <Progress
              value={percent ?? undefined}
              aria-label="Stage progress"
              className={cn('h-1.5', percent === null && 'animate-pulse')}
            />
            <p className="text-xs text-muted-foreground tabular-nums">
              {progress.message ?? (progress.stage ? `${stageLabel(progress.stage)}…` : 'Starting…')}
              {determinate && progress.stage === 'FETCH' && ` of ${formatBytes(progress.total)}`}
            </p>
          </>
        )}
      </div>
    </div>
  )
}
