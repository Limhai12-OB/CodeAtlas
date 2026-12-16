import { ChevronDown, ChevronRight, ExternalLink, FlaskConical, Play, Square } from 'lucide-react'
import { useMemo, useState, type FormEvent } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { SnapshotView } from '@/api/analyses'
import {
  useCancelTestRun,
  useStartTestRun,
  useTestRun,
  useTestRuns,
  useTestTargets,
  type Outcome,
  type TestResultView,
  type TestRunView,
} from '@/api/testing'
import { SnapshotGate } from '@/components/SnapshotGate'
import { ErrorState, InlineError, Spinner } from '@/components/StatusViews'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { Progress } from '@/components/ui/progress'
import { httpMethodStyle } from '@/lib/architecture'
import { formatDateTime, formatDuration } from '@/lib/format'
import { cleanAuthValue, OUTCOMES, OUTCOME_STYLES, unauthorizedShare } from '@/lib/testing'
import { cn } from '@/lib/utils'

/** Endpoint Tests: smoke requests from every endpoint of an analysis to a running copy of the application. */
export function EndpointTestsPage() {
  return (
    <SnapshotGate icon={FlaskConical} emptyText="Endpoint tests send requests to the endpoints found by a completed analysis.">
      {(snapshot) => <EndpointTests key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

function EndpointTests({ snapshot }: { snapshot: SnapshotView }) {
  const targets = useTestTargets()
  const runs = useTestRuns(snapshot.id)
  const [search, setSearch] = useSearchParams()
  const selectRun = (id: string) =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      next.set('run', id)
      next.delete('outcome')
      return next
    })

  if (targets.isPending || runs.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (targets.isError) return <ErrorState message={targets.error.message} onRetry={() => targets.refetch()} />
  if (runs.isError) return <ErrorState message={runs.error.message} onRetry={() => runs.refetch()} />

  const runId = search.get('run') ?? runs.data[0]?.id ?? null
  const running = runs.data.some((r) => r.status === 'RUNNING')

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto flex max-w-6xl flex-col gap-6 p-6">
        <header className="flex flex-col gap-1">
          <h1 className="text-lg font-semibold">Endpoint Tests</h1>
          <p className="max-w-3xl text-[13px] text-muted-foreground">
            Sends one request to every endpoint this analysis found, with sample values for required parameters and a
            JSON body built from the body type, then grades each response. Samples are made up, so a rejected request
            is shown as inconclusive rather than failed.
          </p>
        </header>
        {targets.data.enabled ? (
          <StartForm snapshotId={snapshot.id} targets={targets.data.targets} running={running} onStarted={selectRun} />
        ) : (
          <TestingDisabled />
        )}
        {runs.data.length > 0 && runId && (
          <RunPanel snapshotId={snapshot.id} runId={runId} runs={runs.data} onSelectRun={selectRun} />
        )}
      </div>
    </div>
  )
}

function TestingDisabled() {
  return (
    <section role="note" className="flex max-w-3xl flex-col gap-2 rounded-lg border bg-muted/30 p-4 text-[13px]">
      <p className="font-medium">Endpoint tests are off on this server</p>
      <p className="text-muted-foreground">
        Requests only go to base URLs the operator allows, so nobody can use this server to reach other hosts. To
        enable tests, set <code className="font-mono text-xs">CODEATLAS_TESTING_TARGETS</code> to a comma-separated
        list of URLs where the application runs, for example{' '}
        <code className="font-mono text-xs">http://host.docker.internal:8080</code> for an app on the Docker host,
        then restart CodeAtlas. Never list production.
      </p>
    </section>
  )
}

function StartForm({
  snapshotId,
  targets,
  running,
  onStarted,
}: {
  snapshotId: string
  targets: string[]
  running: boolean
  onStarted: (runId: string) => void
}) {
  const start = useStartTestRun(snapshotId)
  const [target, setTarget] = useState(targets[0] ?? '')
  const [includeWrites, setIncludeWrites] = useState(false)
  const [headerName, setHeaderName] = useState('Authorization')
  const [headerValue, setHeaderValue] = useState('')
  const [confirming, setConfirming] = useState(false)
  const cleaned = cleanAuthValue(headerName, headerValue)

  const launch = () =>
    start.mutate(
      {
        target,
        includeWrites,
        authHeader: cleaned.value ? { name: headerName.trim(), value: cleaned.value } : null,
      },
      {
        onSuccess: (run) => {
          setHeaderValue('') // the secret is not kept in the page once it has been sent
          onStarted(run.id)
        },
      },
    )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (includeWrites) setConfirming(true)
    else launch()
  }

  return (
    <form onSubmit={submit} aria-label="Start endpoint test" className="flex flex-col gap-4 rounded-lg border p-4 text-[13px]">
      <div className="grid gap-4 md:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
        <label className="flex flex-col gap-1.5">
          <span className="text-xs font-medium text-muted-foreground">Target</span>
          <select
            value={target}
            onChange={(e) => setTarget(e.target.value)}
            className="h-8 rounded-md border bg-background px-2 font-mono text-xs"
            aria-label="Target"
          >
            {targets.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>
        </label>
        <fieldset className="flex flex-col gap-1.5">
          <legend className="mb-1.5 text-xs font-medium text-muted-foreground">Auth header (optional, this run only)</legend>
          <div className="flex gap-2">
            <Input
              value={headerName}
              onChange={(e) => setHeaderName(e.target.value)}
              aria-label="Header name"
              className="h-8 w-40 font-mono text-xs"
              autoComplete="off"
              spellCheck={false}
            />
            <Input
              type="password"
              value={headerValue}
              onChange={(e) => setHeaderValue(e.target.value)}
              aria-label="Header value"
              placeholder="Bearer …"
              className="h-8 flex-1 font-mono text-xs"
              autoComplete="off"
              spellCheck={false}
              aria-describedby="auth-header-note"
            />
          </div>
          <div id="auth-header-note" aria-live="polite" className="text-xs">
            {cleaned.warning && <p className="text-amber-700 dark:text-amber-300">{cleaned.warning}</p>}
            {cleaned.fixes.length > 0 && (
              <p className="text-muted-foreground">Will be sent tidied: {cleaned.fixes.join(', ')}.</p>
            )}
          </div>
        </fieldset>
      </div>
      <div className="flex items-start gap-2">
        <Checkbox id="include-writes" checked={includeWrites} onCheckedChange={(v) => setIncludeWrites(v === true)} />
        <label htmlFor="include-writes" className="leading-snug">
          Include write requests (POST, PUT, PATCH, DELETE)
          <span className="block text-xs text-muted-foreground">
            They can create, change or delete data in the target. Reads are sent first and deletes last.
          </span>
        </label>
      </div>
      <div className="flex flex-wrap items-center gap-3">
        <Button type="submit" size="sm" disabled={running || start.isPending || !target}>
          <Play className="size-3.5" aria-hidden="true" />
          {start.isPending ? 'Starting…' : 'Test Endpoints'}
        </Button>
        {running && <span className="text-xs text-muted-foreground">A test of this project is running.</span>}
        <span className="text-xs text-muted-foreground">
          The header value is sent with this run only and is never stored.
        </span>
      </div>
      {start.isError && <InlineError>{start.error.message}</InlineError>}

      <AlertDialog open={confirming} onOpenChange={setConfirming}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Send write requests to {target}?</AlertDialogTitle>
            <AlertDialogDescription>
              POST, PUT, PATCH and DELETE requests with sample data are sent to every write endpoint. They can create,
              change or delete data there. Only continue if this is a test environment.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={launch}>Send write requests</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </form>
  )
}

/**
 * Shown when a run sent an auth header but most answers were 401. A valid credential without permission gets 403, so
 * mostly 401 means the target did not accept the header at all.
 */
function RejectedHeaderNote({ results }: { results: TestResultView[] }) {
  const { answered, unauthorized } = unauthorizedShare(results)
  if (unauthorized === 0 || unauthorized * 2 < answered) return null
  return (
    <section
      role="note"
      aria-label="Auth header rejected"
      className="flex max-w-3xl flex-col gap-1 rounded-lg border border-amber-500/40 bg-amber-500/10 p-3 text-[13px]"
    >
      <p className="font-medium">The target rejected the auth header</p>
      <p className="text-muted-foreground">
        {unauthorized} of {answered} answers were 401 Unauthorized. A valid header without permission gets 403 instead,
        so the target did not accept this one. Check that the value reads{' '}
        <code className="font-mono text-xs">Bearer &lt;token&gt;</code>, with the scheme spelled right and written
        once, and that the token has not expired, then run again with a fresh one.
      </p>
    </section>
  )
}

function RunPanel({
  snapshotId,
  runId,
  runs,
  onSelectRun,
}: {
  snapshotId: string
  runId: string
  runs: TestRunView[]
  onSelectRun: (id: string) => void
}) {
  const detail = useTestRun(snapshotId, runId)
  const cancel = useCancelTestRun(snapshotId)
  const [search, setSearch] = useSearchParams()
  const filter = (search.get('outcome') ?? '') as Outcome | ''
  const setFilter = (o: Outcome | '') =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      if (o) next.set('outcome', o)
      else next.delete('outcome')
      return next
    })

  const results = useMemo(() => {
    const list = detail.data?.results ?? []
    return filter ? list.filter((r) => r.outcome === filter) : list
  }, [detail.data, filter])

  if (detail.isPending) return <Spinner />
  if (detail.isError) return <ErrorState message={detail.error.message} onRetry={() => detail.refetch()} />

  const run = detail.data.run
  const percent = run.total ? Math.round((run.completed / run.total) * 100) : 100

  return (
    <section aria-label="Test run" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-3">
        <h2 className="text-sm font-medium">Run</h2>
        {runs.length > 1 && (
          <select
            value={runId}
            onChange={(e) => onSelectRun(e.target.value)}
            className="h-7 rounded-md border bg-background px-2 text-[12.5px]"
            aria-label="Run"
          >
            {runs.map((r) => (
              <option key={r.id} value={r.id}>
                {formatDateTime(r.startedAt)} · {r.target}
                {r.status === 'RUNNING' ? ' · running' : ''}
              </option>
            ))}
          </select>
        )}
        <RunStatusText run={run} />
        {run.status === 'RUNNING' && (
          <Button size="sm" variant="outline" className="h-7" disabled={cancel.isPending} onClick={() => cancel.mutate(run.id)}>
            <Square className="size-3" aria-hidden="true" /> Cancel
          </Button>
        )}
      </div>
      <p className="text-xs text-muted-foreground">
        <span className="font-mono">{run.target}</span> · {run.includeWrites ? 'reads and writes' : 'reads only'}
        {run.withAuth && ' · with auth header'} · started {formatDateTime(run.startedAt)}
      </p>
      {run.status === 'RUNNING' && (
        <div className="flex items-center gap-3">
          <Progress value={percent} className="h-1.5 max-w-md" aria-label="Progress" />
          <span className="text-xs text-muted-foreground tabular-nums">
            {run.completed} / {run.total}
          </span>
        </div>
      )}
      {run.errorMessage && <InlineError>{run.errorMessage}</InlineError>}
      {run.withAuth && run.status !== 'RUNNING' && <RejectedHeaderNote results={detail.data.results} />}
      {cancel.isError && <InlineError>{cancel.error.message}</InlineError>}

      <ul aria-label="Outcomes" className="flex flex-wrap gap-2">
        {OUTCOMES.filter((o) => (run.counts[o] ?? 0) > 0).map((o) => (
          <li key={o}>
            <button
              type="button"
              title={OUTCOME_STYLES[o].hint}
              aria-pressed={filter === o}
              onClick={() => setFilter(filter === o ? '' : o)}
              className={cn(
                'flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs hover:bg-accent/60',
                filter === o && 'border-foreground/40 bg-accent',
              )}
            >
              <span className={cn('size-2 rounded-full', OUTCOME_STYLES[o].dot)} aria-hidden="true" />
              {OUTCOME_STYLES[o].label}
              <span className="text-muted-foreground tabular-nums">{run.counts[o]}</span>
            </button>
          </li>
        ))}
      </ul>

      <ResultsTable snapshotId={snapshotId} results={results} />
    </section>
  )
}

function RunStatusText({ run }: { run: TestRunView }) {
  const text: Record<TestRunView['status'], string> = {
    RUNNING: 'Running…',
    COMPLETED: 'Completed',
    FAILED: 'Stopped',
    CANCELLED: 'Cancelled',
  }
  return (
    <span className={cn('text-xs', run.status === 'FAILED' ? 'text-destructive' : 'text-muted-foreground')} role="status">
      {text[run.status]}
      {run.finishedAt && ` · ${formatDuration(new Date(run.finishedAt).getTime() - new Date(run.startedAt).getTime())}`}
    </span>
  )
}

function ResultsTable({ snapshotId, results }: { snapshotId: string; results: TestResultView[] }) {
  const [open, setOpen] = useState<number | null>(null)
  if (results.length === 0) return <p className="text-[13px] text-muted-foreground">No results yet.</p>
  return (
    <div className="overflow-hidden rounded-lg border">
      <table className="w-full text-[13px]" aria-label="Results">
        <thead className="bg-muted/40 text-left text-[11px] text-muted-foreground">
          <tr>
            <th className="w-8 px-2 py-1.5" aria-label="Details" />
            <th className="px-3 py-1.5 font-medium">Outcome</th>
            <th className="px-3 py-1.5 font-medium">Endpoint</th>
            <th className="px-3 py-1.5 text-right font-medium">Status</th>
            <th className="px-3 py-1.5 text-right font-medium">Time</th>
            <th className="px-3 py-1.5 font-medium">Message</th>
          </tr>
        </thead>
        <tbody className="divide-y">
          {results.map((r) => (
            <ResultRow
              key={r.id}
              snapshotId={snapshotId}
              result={r}
              open={open === r.id}
              onToggle={() => setOpen(open === r.id ? null : r.id)}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}

function ResultRow({
  snapshotId,
  result: r,
  open,
  onToggle,
}: {
  snapshotId: string
  result: TestResultView
  open: boolean
  onToggle: () => void
}) {
  const { projectId } = useParams()
  const style = OUTCOME_STYLES[r.outcome]
  const label = `${r.httpMethod} ${r.path}`
  return (
    <>
      <tr className={cn(open && 'bg-muted/30')}>
        <td className="px-2 py-1.5 align-top">
          <button
            type="button"
            onClick={onToggle}
            aria-expanded={open}
            aria-label={`Details of ${label}`}
            className="grid size-5 place-items-center rounded hover:bg-accent"
          >
            {open ? <ChevronDown className="size-3.5" /> : <ChevronRight className="size-3.5" />}
          </button>
        </td>
        <td className="px-3 py-1.5 align-top">
          <span className={cn('rounded px-1.5 py-0.5 text-[11px] font-medium whitespace-nowrap', style.badge)}>{style.label}</span>
        </td>
        <td className="px-3 py-1.5 align-top">
          <span className="flex items-center gap-2">
            <span
              className={cn('w-14 shrink-0 rounded px-1 py-0.5 text-center font-mono text-[10.5px] font-semibold', httpMethodStyle(r.httpMethod))}
            >
              {r.httpMethod}
            </span>
            <span className="font-mono text-[12.5px] break-all">{r.path}</span>
          </span>
        </td>
        <td className="px-3 py-1.5 text-right align-top font-mono text-xs tabular-nums">{r.statusCode ?? '–'}</td>
        <td className="px-3 py-1.5 text-right align-top text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {r.durationMillis === null ? '–' : `${r.durationMillis} ms`}
        </td>
        <td className="px-3 py-1.5 align-top text-xs">{r.message}</td>
      </tr>
      {open && (
        <tr className="bg-muted/30">
          <td />
          <td colSpan={5} className="px-3 pt-1 pb-3">
            <div className="flex flex-col gap-2 text-xs" aria-label={`Request and response of ${label}`} role="group">
              {r.url && (
                <p>
                  <span className="text-muted-foreground">Sent </span>
                  <span className="font-mono break-all">
                    {r.httpMethod} {r.url}
                  </span>
                </p>
              )}
              {r.requestBody && <Excerpt title="Request body" text={r.requestBody} />}
              {r.responseType && (
                <p>
                  <span className="text-muted-foreground">Response type </span>
                  <span className="font-mono">{r.responseType}</span>
                </p>
              )}
              {r.responseExcerpt && <Excerpt title="Response" text={r.responseExcerpt} />}
              <Link
                to={`/p/${projectId}/api?snapshot=${snapshotId}&endpoint=${r.endpointId}`}
                className="inline-flex w-fit items-center gap-1 text-muted-foreground underline-offset-2 hover:text-foreground hover:underline"
              >
                Open in API Explorer <ExternalLink className="size-3" aria-hidden="true" />
              </Link>
            </div>
          </td>
        </tr>
      )}
    </>
  )
}

function Excerpt({ title, text }: { title: string; text: string }) {
  return (
    <div className="flex flex-col gap-1">
      <span className="text-muted-foreground">{title}</span>
      <pre className="max-h-60 overflow-auto rounded-md border bg-background p-2 font-mono text-[11.5px] whitespace-pre-wrap break-all">
        {text}
      </pre>
    </div>
  )
}
