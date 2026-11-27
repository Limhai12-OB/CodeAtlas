import { AlertTriangle, ArrowRight, Download, LayoutDashboard } from 'lucide-react'
import { Link, useParams } from 'react-router'
import type { SnapshotView } from '@/api/analyses'
import { reportMarkdownUrl, useReport, type Report } from '@/api/insights'
import { SeverityBadge } from '@/components/SeverityBadge'
import { SnapshotGate } from '@/components/SnapshotGate'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { LAYERS, roleLabel } from '@/lib/architecture'
import { SEVERITY_STYLES } from '@/lib/issues'
import { shortSha } from '@/lib/format'
import { cn } from '@/lib/utils'

/** Overview: the architecture report of the latest completed analysis, with the Markdown export. */
export function OverviewPage() {
  return (
    <SnapshotGate icon={LayoutDashboard} emptyText="The overview summarises the latest completed analysis.">
      {(snapshot) => <Overview key={snapshot.id} snapshot={snapshot} />}
    </SnapshotGate>
  )
}

function Overview({ snapshot }: { snapshot: SnapshotView }) {
  const report = useReport(snapshot.id)
  if (report.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (report.isError) return <ErrorState message={report.error.message} onRetry={() => report.refetch()} />
  return <ReportView snapshotId={snapshot.id} report={report.data} />
}

function ReportView({ snapshotId, report }: { snapshotId: string; report: Report }) {
  const { projectId } = useParams()
  const h = report.header
  const typesTotal = report.layers.reduce((n, l) => n + l.count, 0)
  const cyclePackages = report.packages.filter((p) => p.inCycle).length

  return (
    <div className="mx-auto flex max-w-6xl flex-col gap-6 p-6 text-[13px]">
      <header className="flex flex-wrap items-start gap-3">
        <div className="min-w-0 flex-1">
          {/* The sidebar already carries the page's h1 (the project name). */}
          <h2 className="text-xl font-semibold">Overview</h2>
          <p className="text-muted-foreground">
            {h.ref || h.commitSha ? (
              <>
                {h.ref ?? 'commit'}
                {h.commitSha && <span className="font-mono"> @ {shortSha(h.commitSha)}</span>}
              </>
            ) : (
              h.sourceLabel
            )}
            {h.analysedAt && <> · analysed {new Date(h.analysedAt).toLocaleString()}</>} · engine {h.engineVersion}
          </p>
        </div>
        <Button asChild variant="outline" size="sm">
          <a href={reportMarkdownUrl(snapshotId)} download>
            <Download className="size-3.5" aria-hidden="true" /> Download report (.md)
          </a>
        </Button>
      </header>

      <section aria-label="Key figures" className="grid grid-cols-2 gap-3 sm:grid-cols-4 lg:grid-cols-7">
        {report.figures.map((f) => (
          <div key={f.label} className="rounded-lg border p-3">
            <div className="text-lg font-semibold tabular-nums">{f.value}</div>
            <div className="text-[11.5px] text-muted-foreground">{f.label}</div>
          </div>
        ))}
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <section aria-labelledby="ov-issues" className="flex flex-col gap-2 rounded-lg border p-4">
          <div className="flex items-center">
            <h2 id="ov-issues" className="font-medium">
              Architecture issues
            </h2>
            <Link to={`/p/${projectId}/issues`} className="ml-auto inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
              All issues <ArrowRight className="size-3" aria-hidden="true" />
            </Link>
          </div>
          <p className="flex flex-wrap gap-3 text-xs">
            {report.issuesBySeverity.map((s) => (
              <span key={s.severity} className="inline-flex items-center gap-1.5">
                <span className={cn('size-2 rounded-full', SEVERITY_STYLES[s.severity].dot)} aria-hidden="true" />
                {s.count} {SEVERITY_STYLES[s.severity].label.toLowerCase()}
              </span>
            ))}
          </p>
          {report.issues.length === 0 ? (
            <p className="text-muted-foreground">No issues found by the rules.</p>
          ) : (
            <ul className="flex flex-col gap-1">
              {report.issues.slice(0, 6).map((i) => (
                <li key={i.id}>
                  <Link to={`/p/${projectId}/issues?issue=${i.id}`} className="flex items-start gap-2 rounded px-1 py-1 hover:bg-accent/60">
                    <SeverityBadge severity={i.severity} className="mt-0.5" />
                    <span>{i.title}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section aria-labelledby="ov-layers" className="flex flex-col gap-3 rounded-lg border p-4">
          <h2 id="ov-layers" className="font-medium">
            Layers
          </h2>
          <div className="flex h-2.5 overflow-hidden rounded-full bg-muted" aria-hidden="true">
            {report.layers.map((l) => (
              <div
                key={l.name}
                className={cn(LAYERS[l.name]?.dot ?? 'bg-foreground/15')}
                style={{ width: `${(100 * l.count) / Math.max(1, typesTotal)}%` }}
              />
            ))}
          </div>
          <ul className="grid grid-cols-2 gap-x-4 gap-y-1">
            {report.layers.map((l) => (
              <li key={l.name} className="flex items-center gap-2">
                <span className={cn('size-2 rounded-full', LAYERS[l.name]?.dot ?? 'bg-foreground/15')} aria-hidden="true" />
                {LAYERS[l.name]?.label ?? (l.name === '(none)' ? 'No Spring role' : l.name)}
                <span className="ml-auto tabular-nums text-muted-foreground">{l.count}</span>
              </li>
            ))}
          </ul>
          {report.roles.length > 0 && (
            <p className="text-xs text-muted-foreground">
              {report.roles.map((r) => `${r.count} ${roleLabel(r.name).toLowerCase()}`).join(' · ')}
            </p>
          )}
        </section>

        <section aria-labelledby="ov-deps" className="flex flex-col gap-2 rounded-lg border p-4">
          <div className="flex items-center">
            <h2 id="ov-deps" className="font-medium">
              Packages
            </h2>
            <Link to={`/p/${projectId}/dependencies`} className="ml-auto inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
              Dependencies <ArrowRight className="size-3" aria-hidden="true" />
            </Link>
          </div>
          <p className="text-muted-foreground">
            {report.packages.length} packages
            {report.cycles.length > 0
              ? ` · ${report.cycles.length} ${report.cycles.length === 1 ? 'cycle' : 'cycles'} involving ${cyclePackages} packages`
              : ' · no package cycles'}
          </p>
          <ul className="flex flex-col gap-0.5">
            {[...report.packages]
              .sort((a, b) => b.types - a.types)
              .slice(0, 6)
              .map((p) => (
                <li key={p.id} className="flex items-center gap-2">
                  <span className="truncate font-mono text-[12px]" title={p.name}>
                    {p.name}
                  </span>
                  {p.inCycle && <span className="size-1.5 shrink-0 rounded-full bg-rose-500" aria-label="in a cycle" />}
                  <span className="ml-auto shrink-0 tabular-nums text-muted-foreground">{p.types} types</span>
                </li>
              ))}
          </ul>
        </section>

        <section aria-labelledby="ov-api" className="flex flex-col gap-2 rounded-lg border p-4">
          <div className="flex items-center">
            <h2 id="ov-api" className="font-medium">
              HTTP endpoints ({report.endpointCount})
            </h2>
            <Link to={`/p/${projectId}/api`} className="ml-auto inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
              API Explorer <ArrowRight className="size-3" aria-hidden="true" />
            </Link>
          </div>
          {report.endpoints.length === 0 ? (
            <p className="text-muted-foreground">No Spring MVC endpoints were found.</p>
          ) : (
            <ul className="flex flex-col gap-0.5 font-mono text-[12px]">
              {report.endpoints.slice(0, 6).map((e) => (
                <li key={`${e.httpMethod} ${e.path}`} className="flex gap-2">
                  <span className="w-14 shrink-0 text-muted-foreground">{e.httpMethod}</span>
                  <span className="truncate">{e.path}</span>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>

      {report.modules.length > 1 && (
        <section aria-labelledby="ov-modules" className="rounded-lg border p-4">
          <h2 id="ov-modules" className="mb-2 font-medium">
            Modules ({report.modules.length})
          </h2>
          <ul className="flex flex-wrap gap-1.5">
            {report.modules.map((m) => (
              <li key={m.path} className="rounded border px-1.5 py-0.5 font-mono text-[11.5px]" title={`${m.path} · ${m.buildSystem}`}>
                {m.name}
              </li>
            ))}
          </ul>
        </section>
      )}

      <section aria-labelledby="ov-limits" className="rounded-lg border border-amber-500/30 bg-amber-500/[0.03] p-4">
        <h2 id="ov-limits" className="mb-2 flex items-center gap-2 font-medium">
          <AlertTriangle className="size-4 text-amber-500" aria-hidden="true" /> Limitations of this analysis
        </h2>
        <ul className="flex list-disc flex-col gap-1 pl-5 text-muted-foreground">
          {report.limitations.map((l) => (
            <li key={l}>{l}</li>
          ))}
        </ul>
      </section>
    </div>
  )
}
