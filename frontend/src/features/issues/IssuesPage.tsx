import { ExternalLink, FileCode2, Info, ShieldAlert, ShieldCheck } from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { SnapshotView } from '@/api/analyses'
import { useIssues, type Issue, type IssueList, type IssueType, type Severity } from '@/api/insights'
import { SeverityBadge } from '@/components/SeverityBadge'
import { SnapshotGate } from '@/components/SnapshotGate'
import { SourcePreview } from '@/components/SourcePreview'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { ISSUE_TYPE_LABELS, SEVERITIES, SEVERITY_STYLES } from '@/lib/issues'
import { cn } from '@/lib/utils'

/** Architecture Issues: rule-based findings, each with evidence that opens the source. */
export function IssuesPage() {
  return (
    <SnapshotGate icon={ShieldAlert} emptyText="Architecture issues are found in the code graph of a completed analysis.">
      {(snapshot) => <Issues key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

function Issues({ snapshot }: { snapshot: SnapshotView }) {
  const issues = useIssues(snapshot.id)
  const [search, setSearch] = useSearchParams()
  const severityParam = search.get('severity')
  const severities = useMemo(() => (severityParam?.split(',').filter(Boolean) ?? []) as Severity[], [severityParam])
  const type = (search.get('type') ?? '') as IssueType | ''
  const selectedId = search.get('issue')
  const update = (patch: Record<string, string | null>) =>
    setSearch((prev) => {
      const next = new URLSearchParams(prev)
      for (const [k, v] of Object.entries(patch)) {
        if (v === null || v === '') next.delete(k)
        else next.set(k, v)
      }
      return next
    })

  const filtered = useMemo(
    () =>
      (issues.data?.items ?? []).filter(
        (i) => (severities.length === 0 || severities.includes(i.severity)) && (!type || i.type === type),
      ),
    [issues.data, severities, type],
  )

  if (issues.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (issues.isError) return <ErrorState message={issues.error.message} onRetry={() => issues.refetch()} />

  const data = issues.data
  const selected = data.items.find((i) => i.id === selectedId) ?? null

  return (
    <div className="flex h-full min-h-0">
      <nav aria-label="Issues" className="flex w-[420px] shrink-0 flex-col border-r">
        <div className="flex flex-col gap-2 border-b p-3">
          <div className="flex flex-wrap gap-1" role="group" aria-label="Severity">
            {SEVERITIES.map((s) => {
              const count = data.bySeverity.find((c) => c.severity === s)?.count ?? 0
              const active = severities.includes(s)
              return (
                <button
                  key={s}
                  type="button"
                  aria-pressed={active}
                  onClick={() =>
                    update({ severity: (active ? severities.filter((x) => x !== s) : [...severities, s]).join(',') || null })
                  }
                  className={cn(
                    'flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-[11.5px]',
                    active ? 'border-primary/60 bg-primary/10 text-foreground' : 'text-muted-foreground hover:text-foreground',
                  )}
                >
                  <span className={cn('size-1.5 rounded-full', SEVERITY_STYLES[s].dot)} aria-hidden="true" />
                  {SEVERITY_STYLES[s].label} {count}
                </button>
              )
            })}
          </div>
          <select
            aria-label="Issue type"
            value={type}
            onChange={(e) => update({ type: e.target.value || null })}
            className="h-7 rounded-md border bg-background px-2 text-[12.5px]"
          >
            <option value="">All types ({data.items.length})</option>
            {data.byType
              .filter((t) => t.count > 0)
              .map((t) => (
                <option key={t.type} value={t.type}>
                  {ISSUE_TYPE_LABELS[t.type]} ({t.count})
                </option>
              ))}
          </select>
        </div>
        <ul className="min-h-0 flex-1 overflow-y-auto py-1">
          {filtered.map((i) => (
            <li key={i.id}>
              <button
                type="button"
                onClick={() => update({ issue: i.id })}
                aria-current={i.id === selectedId ? 'true' : undefined}
                className={cn('flex w-full items-start gap-2 px-3 py-2 text-left hover:bg-accent/60', i.id === selectedId && 'bg-accent')}
              >
                <SeverityBadge severity={i.severity} className="mt-0.5" />
                <span className="flex min-w-0 flex-col">
                  <span className="text-[13px] leading-snug">{i.title}</span>
                  <span className="text-[11px] text-muted-foreground">{ISSUE_TYPE_LABELS[i.type]}</span>
                </span>
              </button>
            </li>
          ))}
          {data.items.length === 0 && (
            <li className="flex flex-col items-center gap-2 px-6 py-10 text-center text-muted-foreground">
              <ShieldCheck className="size-5" aria-hidden="true" />
              No issues found by the rules below.
            </li>
          )}
          {data.items.length > 0 && filtered.length === 0 && (
            <li className="px-3 py-6 text-center text-muted-foreground">No issue matches the filters.</li>
          )}
        </ul>
        <Rules data={data} />
      </nav>
      <main key={selected?.id ?? 'none'} className="min-w-0 flex-1 overflow-y-auto">
        {selected ? (
          <IssueDetail key={selected.id} snapshotId={snapshot.id} issue={selected} />
        ) : (
          <div className="grid h-full place-items-center px-6 text-center text-muted-foreground">
            {data.items.length ? 'Select an issue to see its evidence and how to investigate it.' : 'Nothing to review.'}
          </div>
        )}
      </main>
    </div>
  )
}

function Rules({ data }: { data: IssueList }) {
  return (
    <details className="border-t px-3 py-2 text-[12px]">
      <summary className="cursor-pointer text-muted-foreground hover:text-foreground">
        How issues are found ({data.rules.length} rules{data.notes.length ? `, ${data.notes.length} notes` : ''})
      </summary>
      <ul className="mt-2 flex max-h-64 flex-col gap-1.5 overflow-y-auto">
        {data.rules.map((r) => (
          <li key={r.type}>
            <span className="font-medium">{r.name}:</span> <span className="text-muted-foreground">{r.rule}</span>
          </li>
        ))}
        {data.notes.map((n) => (
          <li key={n} className="flex gap-1.5 text-amber-700 dark:text-amber-400">
            <Info className="mt-0.5 size-3.5 shrink-0" aria-hidden="true" />
            {n}
          </li>
        ))}
      </ul>
    </details>
  )
}

function IssueDetail({ snapshotId, issue }: { snapshotId: string; issue: Issue }) {
  const { projectId } = useParams()
  const [open, setOpen] = useState(0)
  const explorer = (nodeId: number) => `/p/${projectId}/explorer?snapshot=${snapshotId}&node=${nodeId}`
  const shown = issue.evidence[open]

  return (
    <article className="flex max-w-4xl flex-col gap-5 p-6 text-[13px]" aria-label={issue.title}>
      <header className="flex flex-col gap-2">
        <div className="flex items-center gap-2">
          <SeverityBadge severity={issue.severity} />
          <span className="text-xs text-muted-foreground">{ISSUE_TYPE_LABELS[issue.type]}</span>
          <span className="ml-auto font-mono text-[10.5px] text-muted-foreground" title="Stable issue id">
            {issue.id}
          </span>
        </div>
        <h1 className="text-lg font-semibold leading-snug">{issue.title}</h1>
        <p>{issue.description}</p>
        {issue.primaryNode && (
          <Link to={explorer(issue.primaryNode.id)} className="inline-flex w-fit items-center gap-1 text-xs underline-offset-2 hover:underline">
            Open {issue.primaryNode.name} in explorer <ExternalLink className="size-3" aria-hidden="true" />
          </Link>
        )}
      </header>

      <section aria-labelledby="why">
        <h2 id="why" className="mb-1 text-xs font-medium text-muted-foreground">
          Why it matters
        </h2>
        <p>{issue.whyItMatters}</p>
      </section>

      {Object.keys(issue.metrics).length > 0 && (
        <dl className="grid grid-cols-[180px_1fr] gap-x-3 gap-y-1">
          {Object.entries(issue.metrics).map(([k, v]) => (
            <div key={k} className="contents">
              <dt className="text-muted-foreground">{k}</dt>
              <dd className="break-words">{v}</dd>
            </div>
          ))}
        </dl>
      )}

      <section aria-labelledby="evidence" className="flex flex-col gap-2">
        <h2 id="evidence" className="text-xs font-medium text-muted-foreground">
          Evidence ({issue.evidence.length})
        </h2>
        <ul className="flex flex-col gap-1">
          {issue.evidence.map((ev, k) => (
            <li key={k}>
              <button
                type="button"
                aria-pressed={open === k}
                onClick={() => setOpen(k)}
                className={cn('flex w-full items-center gap-2 rounded-md border px-2.5 py-1.5 text-left hover:bg-accent/60', open === k && 'border-primary/60 bg-primary/5')}
              >
                <FileCode2 className="size-3.5 shrink-0 text-muted-foreground" aria-hidden="true" />
                <span className="truncate">{ev.label}</span>
                <span className="ml-auto shrink-0 font-mono text-[11px] text-muted-foreground">
                  {ev.path.split('/').pop()}:{ev.line}
                </span>
              </button>
            </li>
          ))}
        </ul>
        {shown && <SourcePreview snapshotId={snapshotId} path={shown.path} line={shown.line} />}
      </section>

      <section aria-labelledby="steps">
        <h2 id="steps" className="mb-1 text-xs font-medium text-muted-foreground">
          How to investigate
        </h2>
        <ol className="flex list-decimal flex-col gap-1 pl-5">
          {issue.investigationSteps.map((s) => (
            <li key={s}>{s}</li>
          ))}
        </ol>
      </section>

      {issue.nodes.length > 1 && (
        <section aria-labelledby="involved">
          <h2 id="involved" className="mb-1 text-xs font-medium text-muted-foreground">
            Involved ({issue.nodes.length})
          </h2>
          <ul className="flex flex-wrap gap-1.5">
            {issue.nodes.map((n) => (
              <li key={n.id}>
                <Link to={explorer(n.id)} className="rounded border px-1.5 py-0.5 font-mono text-[11px] hover:bg-accent">
                  {n.name}
                </Link>
              </li>
            ))}
          </ul>
        </section>
      )}
    </article>
  )
}
