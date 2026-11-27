import type { ReactNode } from 'react'
import type { SnapshotDetail } from '@/api/analyses'
import { formatCount } from '@/lib/format'
import { cn } from '@/lib/utils'

type CodeSummary = NonNullable<SnapshotDetail['code']>
type Counts = CodeSummary['calls']

const KIND_LABELS: Record<string, string> = {
  CALLS: 'Calls',
  REFERENCES: 'References',
  IMPORTS: 'Imports',
  EXTENDS: 'Extends',
  IMPLEMENTS: 'Implements',
}

function Section({ title, aside, children }: { title: string; aside?: ReactNode; children: ReactNode }) {
  return (
    <section className="flex flex-col gap-2.5">
      <div className="flex items-baseline justify-between gap-2">
        <h3 className="text-xs font-medium tracking-wide text-muted-foreground uppercase">{title}</h3>
        {aside && <span className="text-xs text-muted-foreground">{aside}</span>}
      </div>
      {children}
    </section>
  )
}

const count = (code: CodeSummary, ...kinds: string[]) =>
  code.nodes.filter((n) => kinds.includes(n.kind)).reduce((sum, n) => sum + n.count, 0)

/** Resolution breakdown as one bar: exact, inferred, library, platform, unresolved. */
function ResolutionBar({ counts, label }: { counts: Counts; label: string }) {
  const segments = [
    { key: 'resolved', value: counts.resolved, label: 'Resolved', className: 'bg-primary' },
    { key: 'inferred', value: counts.inferred, label: 'Inferred', className: 'bg-primary/45' },
    { key: 'external', value: counts.external, label: 'Library', className: 'bg-foreground/35' },
    { key: 'jdk', value: counts.jdk, label: 'Java platform', className: 'bg-foreground/15' },
    { key: 'unresolved', value: counts.unresolved, label: 'Unresolved', className: 'bg-destructive' },
  ]
  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-baseline justify-between text-[13px]">
        <span>{label}</span>
        <span className="font-mono text-xs text-muted-foreground tabular-nums">
          {counts.classifiedPercent}% classified · {formatCount(counts.total)}
        </span>
      </div>
      <div className="flex h-2 overflow-hidden rounded-full bg-muted" role="img" aria-label={`${label}: ${counts.classifiedPercent}% classified`}>
        {segments.map((s) =>
          s.value > 0 ? (
            <div key={s.key} className={s.className} style={{ width: `${(s.value / Math.max(counts.total, 1)) * 100}%` }} />
          ) : null,
        )}
      </div>
      <ul className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
        {segments.map((s) => (
          <li key={s.key} className="flex items-center gap-1.5">
            <span className={cn('size-2 rounded-sm', s.className)} aria-hidden="true" />
            {s.label} <span className="font-mono tabular-nums">{formatCount(s.value)}</span>
          </li>
        ))}
      </ul>
    </div>
  )
}

export function CodePanel({ code }: { code: CodeSummary }) {
  const types = count(code, 'CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')
  const relationships = code.edges.reduce((sum, e) => sum + e.total, 0)
  const figures: [string, string][] = [
    ['Types', formatCount(types)],
    ['Methods', formatCount(count(code, 'METHOD', 'CONSTRUCTOR'))],
    ['Fields', formatCount(count(code, 'FIELD'))],
    ['Packages', formatCount(count(code, 'PACKAGE'))],
    ['Relationships', formatCount(relationships)],
    ['Parse errors', formatCount(code.filesWithErrors)],
  ]

  return (
    <div className="flex flex-col gap-7">
      <dl className="grid grid-cols-3 divide-x divide-y rounded-lg border sm:grid-cols-6 sm:divide-y-0" aria-label="Code structure">
        {figures.map(([label, value]) => (
          <div key={label} className="px-3 py-2.5">
            <dt className="text-[11px] text-muted-foreground">{label}</dt>
            <dd className="mt-0.5 font-mono text-[15px] font-medium tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>

      <Section title="Resolution" aside={`${formatCount(code.filesParsed)} Java files`}>
        <div className="flex flex-col gap-5">
          <ResolutionBar counts={code.calls} label="Call sites" />
          <ResolutionBar counts={code.typeReferences} label="Type references" />
        </div>
      </Section>

      <Section title="Relationships">
        <div className="overflow-hidden rounded-lg border">
          <table className="w-full text-[13px]">
            <thead className="bg-muted/40 text-left text-[11px] text-muted-foreground">
              <tr>
                <th className="px-3 py-1.5 font-medium">Kind</th>
                <th className="px-3 py-1.5 text-right font-medium">Total</th>
                <th className="px-3 py-1.5 text-right font-medium">Resolved</th>
                <th className="px-3 py-1.5 text-right font-medium">Inferred</th>
                <th className="px-3 py-1.5 text-right font-medium">Library</th>
              </tr>
            </thead>
            <tbody className="divide-y font-mono text-xs tabular-nums">
              {code.edges.map((e) => (
                <tr key={e.kind}>
                  <td className="px-3 py-1.5 font-sans text-[13px]">{KIND_LABELS[e.kind] ?? e.kind}</td>
                  <td className="px-3 py-1.5 text-right">{formatCount(e.total)}</td>
                  <td className="px-3 py-1.5 text-right">{formatCount(e.resolved)}</td>
                  <td className="px-3 py-1.5 text-right text-muted-foreground">{formatCount(e.inferred)}</td>
                  <td className="px-3 py-1.5 text-right text-muted-foreground">{formatCount(e.external)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Section>

      {code.hotspots.length > 0 && (
        <Section title="Most referenced types" aside="by number of other types depending on them">
          <ol className="flex flex-col divide-y rounded-lg border text-[13px]">
            {code.hotspots.map((h) => (
              <li key={h.key} className="flex items-center justify-between gap-3 px-3 py-1.5">
                <div className="min-w-0">
                  <span className="font-medium">{h.name}</span>{' '}
                  <span className="text-[11px] text-muted-foreground lowercase">{h.kind}</span>
                  <p className="truncate font-mono text-[11px] text-muted-foreground" title={h.qualifiedName}>
                    {h.qualifiedName}
                  </p>
                </div>
                <span className="shrink-0 font-mono text-xs text-muted-foreground tabular-nums">
                  {h.fanIn} in · {h.fanOut} out
                </span>
              </li>
            ))}
          </ol>
        </Section>
      )}

      {(code.topUnresolved.length > 0 || code.diagnosticSample.length > 0) && (
        <Section title="Diagnostics" aside={code.diagnostics.map((d) => `${d.count} ${d.kind.toLowerCase().replaceAll('_', ' ')}`).join(' · ')}>
          {code.topUnresolved.length > 0 && (
            <ul className="flex flex-col gap-1 font-mono text-xs">
              {code.topUnresolved.map((u) => (
                <li key={u.category + u.subject} className="flex justify-between gap-3">
                  <span className="truncate" title={u.subject}>
                    {u.subject}
                  </span>
                  <span className="shrink-0 text-muted-foreground">
                    {u.count}× {u.category === 'UNRESOLVED_CALL' ? 'call' : 'type'}
                  </span>
                </li>
              ))}
            </ul>
          )}
          {code.diagnosticSample.length > 0 && (
            <details className="text-[13px]">
              <summary className="cursor-pointer text-muted-foreground">Where they occur</summary>
              <ul className="mt-1.5 ml-4 flex flex-col gap-0.5 font-mono text-xs text-muted-foreground">
                {code.diagnosticSample.map((d) => (
                  <li key={`${d.filePath}:${d.line}:${d.message}`}>
                    {d.filePath}:{d.line} <span className="opacity-70">· {d.message}</span>
                  </li>
                ))}
              </ul>
            </details>
          )}
        </Section>
      )}
    </div>
  )
}
