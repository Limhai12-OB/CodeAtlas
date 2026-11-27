import { AlertTriangle, Ban, Play, Upload } from 'lucide-react'
import { useRef, useState } from 'react'
import { useParams, useSearchParams } from 'react-router'
import {
  isActive,
  useAnalysisHistory,
  useCancelAnalysis,
  useSnapshot,
  useSnapshotEvents,
  useStartAnalysis,
  useUploadArchive,
  type SnapshotView,
} from '@/api/analyses'
import { useProject, type ProjectSummary } from '@/api/projects'
import { StatusBadge } from '@/components/StatusBadge'
import { ErrorState, InlineError, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { durationBetween, formatDateTime, formatDuration, formatRelative } from '@/lib/format'
import { cn } from '@/lib/utils'
import { InventoryPanel } from './InventoryPanel'
import { RunProgress } from './RunProgress'
import { runOrigin } from './runs'

function AnalyzeAction({ project, busy }: { project: ProjectSummary; busy: boolean }) {
  const start = useStartAnalysis()
  const upload = useUploadArchive()
  const fileInput = useRef<HTMLInputElement>(null)
  const [progress, setProgress] = useState<number | null>(null)
  const [, setSearch] = useSearchParams()

  const select = (snapshotId: string) => setSearch({ run: snapshotId }, { replace: true })

  if (project.sourceType === 'ZIP') {
    return (
      <div className="flex flex-col items-end gap-1">
        <input
          ref={fileInput}
          type="file"
          accept=".zip,application/zip"
          className="hidden"
          aria-label="New archive"
          onChange={(e) => {
            const file = e.target.files?.[0]
            e.target.value = ''
            if (!file) return
            const form = new FormData()
            form.append('archive', file)
            setProgress(0)
            upload.mutate(
              { url: `/api/v1/projects/${project.id}/analyses/upload`, form, onProgress: setProgress },
              { onSuccess: (s) => select(s.snapshotId), onSettled: () => setProgress(null) },
            )
          }}
        />
        <Button size="sm" variant="outline" disabled={busy || upload.isPending} onClick={() => fileInput.current?.click()}>
          <Upload />
          {progress !== null ? `Uploading ${Math.round(progress * 100)}%` : 'Upload new archive'}
        </Button>
        {upload.isError && <span className="text-xs text-destructive">{upload.error.message}</span>}
      </div>
    )
  }

  return (
    <div className="flex flex-col items-end gap-1">
      <Button
        size="sm"
        variant="outline"
        disabled={busy || start.isPending}
        onClick={() => start.mutate({ projectId: project.id }, { onSuccess: (s) => select(s.snapshotId) })}
      >
        <Play />
        {project.sourceType === 'GITHUB' ? `Analyse ${project.defaultBranch ?? 'default branch'}` : 'Analyse again'}
      </Button>
      {start.isError && <span className="text-xs text-destructive">{start.error.message}</span>}
    </div>
  )
}

function RunList({ runs, selectedId, onSelect }: { runs: SnapshotView[]; selectedId?: string; onSelect: (id: string) => void }) {
  return (
    <ul className="flex flex-col" aria-label="Analysis runs">
      {runs.map((run) => {
        const duration = durationBetween(run.startedAt, run.finishedAt)
        return (
          <li key={run.id}>
            <button
              type="button"
              onClick={() => onSelect(run.id)}
              aria-current={run.id === selectedId ? 'true' : undefined}
              className={cn(
                'flex w-full flex-col gap-1 border-b px-4 py-2.5 text-left transition-colors hover:bg-accent/60',
                run.id === selectedId && 'bg-accent',
              )}
            >
              <div className="flex items-center justify-between gap-2">
                <StatusBadge status={run.status} />
                <span className="text-[11px] text-muted-foreground" title={formatDateTime(run.createdAt)}>
                  {formatRelative(run.createdAt)}
                </span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="truncate font-mono text-xs">{runOrigin(run)}</span>
                {duration !== null && (
                  <span className="shrink-0 text-[11px] text-muted-foreground tabular-nums">{formatDuration(duration)}</span>
                )}
              </div>
            </button>
          </li>
        )
      })}
    </ul>
  )
}

function RunDetail({ snapshotId }: { snapshotId: string }) {
  const detail = useSnapshot(snapshotId)
  const cancel = useCancelAnalysis()
  useSnapshotEvents(detail.data?.snapshot)

  if (detail.isPending) {
    return (
      <div className="grid place-items-center py-16">
        <Spinner />
      </div>
    )
  }
  if (detail.isError) return <ErrorState message={detail.error.message} onRetry={() => detail.refetch()} />

  const run = detail.data.snapshot
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex flex-col gap-1">
          <div className="flex items-center gap-2">
            <StatusBadge status={run.status} />
            <h2 className="font-mono text-sm">{runOrigin(run)}</h2>
          </div>
          <p className="text-xs text-muted-foreground">
            Started {formatDateTime(run.startedAt ?? run.createdAt)} · engine {run.engineVersion}
            {run.commitSha && (
              <>
                {' '}
                · <span className="font-mono">{run.commitSha}</span>
              </>
            )}
          </p>
        </div>
        {isActive(run.status) && (
          <Button
            size="sm"
            variant="outline"
            disabled={run.cancelRequested || cancel.isPending}
            onClick={() => cancel.mutate(run.id)}
          >
            <Ban /> {run.cancelRequested ? 'Cancelling…' : 'Cancel'}
          </Button>
        )}
      </header>

      {cancel.isError && <InlineError>{cancel.error.message}</InlineError>}

      {isActive(run.status) && <RunProgress snapshot={run} />}

      {run.status === 'FAILED' && (
        <div role="alert" className="flex gap-2.5 rounded-lg border border-destructive/30 bg-destructive/10 px-3 py-2.5 text-[13px]">
          <AlertTriangle className="mt-0.5 size-4 shrink-0 text-destructive" aria-hidden="true" />
          <div>
            <p className="font-medium text-destructive">Analysis failed</p>
            <p className="mt-0.5 text-foreground/80">{run.errorMessage ?? 'Unknown error'}</p>
          </div>
        </div>
      )}

      {run.status === 'CANCELLED' && <p className="text-[13px] text-muted-foreground">This analysis was cancelled.</p>}

      {run.status === 'COMPLETED' && <InventoryPanel detail={detail.data} />}
    </div>
  )
}

export function HistoryPage() {
  const { projectId } = useParams()
  const project = useProject(projectId)
  const history = useAnalysisHistory(projectId!)
  const [search, setSearch] = useSearchParams()

  if (project.isPending || history.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (project.isError) return <ErrorState message={project.error.message} />
  if (history.isError) return <ErrorState message={history.error.message} onRetry={() => history.refetch()} />

  const runs = history.data
  const selectedId = search.get('run') ?? runs[0]?.id
  const busy = runs.some((r) => isActive(r.status))

  return (
    <div className="flex h-full flex-col">
      <div className="flex items-center justify-between gap-4 border-b px-6 py-3">
        <div>
          <h1 className="font-semibold">Analysis history</h1>
          <p className="text-xs text-muted-foreground">
            {runs.length === 0 ? 'No analyses yet' : `${runs.length} run${runs.length === 1 ? '' : 's'}`}
          </p>
        </div>
        <AnalyzeAction project={project.data} busy={busy} />
      </div>

      {runs.length === 0 ? (
        <div className="flex flex-1 flex-col items-center justify-center gap-2 px-6 text-center">
          <p className="font-medium">No analyses yet</p>
          <p className="max-w-sm text-muted-foreground">
            Start an analysis to inventory this repository's files, modules and source roots.
          </p>
        </div>
      ) : (
        <div className="grid min-h-0 flex-1 grid-cols-[300px_1fr]">
          <div className="min-h-0 overflow-auto border-r">
            <RunList runs={runs} selectedId={selectedId} onSelect={(id) => setSearch({ run: id }, { replace: true })} />
          </div>
          <div className="min-h-0 overflow-auto px-6 py-5">
            {selectedId && <RunDetail key={selectedId} snapshotId={selectedId} />}
          </div>
        </div>
      )}
    </div>
  )
}
