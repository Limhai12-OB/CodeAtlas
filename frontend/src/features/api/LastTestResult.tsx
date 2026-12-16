import { FlaskConical } from 'lucide-react'
import { Link, useParams } from 'react-router'
import { useTestRun, useTestRuns } from '@/api/testing'
import { OUTCOME_STYLES } from '@/lib/testing'
import { cn } from '@/lib/utils'

/** The endpoint's result in the latest endpoint test of this analysis, if there is one. */
export function LastTestResult({ snapshotId, endpointId }: { snapshotId: string; endpointId: number }) {
  const { projectId } = useParams()
  const runs = useTestRuns(snapshotId)
  const latest = runs.data?.[0] ?? null
  const run = useTestRun(snapshotId, latest?.id ?? null)
  const result = run.data?.results.find((r) => r.endpointId === endpointId)
  if (!latest || !result) return null
  const style = OUTCOME_STYLES[result.outcome]
  return (
    <p className="flex flex-wrap items-center gap-2 text-[13px]" aria-label="Last endpoint test">
      <FlaskConical className="size-3.5 text-muted-foreground" aria-hidden="true" />
      <span className="text-muted-foreground">Last test</span>
      <span className={cn('rounded px-1.5 py-0.5 text-[11px] font-medium', style.badge)}>{style.label}</span>
      <span className="text-xs">{result.message}</span>
      {result.durationMillis !== null && (
        <span className="text-xs text-muted-foreground tabular-nums">{result.durationMillis} ms</span>
      )}
      <Link
        to={`/p/${projectId}/tests?snapshot=${snapshotId}&run=${latest.id}`}
        className="text-xs text-muted-foreground underline underline-offset-2 hover:text-foreground"
      >
        See run
      </Link>
    </p>
  )
}
