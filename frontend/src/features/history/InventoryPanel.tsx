import { Info } from 'lucide-react'
import type { ReactNode } from 'react'
import type { InventorySummary, SnapshotDetail } from '@/api/analyses'
import { formatBytes, formatCount, formatDuration } from '@/lib/format'
import { cn } from '@/lib/utils'
import { CodePanel } from './CodePanel'
import { groupLanguages } from './runs'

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

function KeyFigures({ summary }: { summary: InventorySummary }) {
  const figures: [string, string][] = [
    ['Files', formatCount(summary.totals.files)],
    ['Java sources', formatCount(summary.totals.javaSourceFiles)],
    ['Java tests', formatCount(summary.totals.javaTestFiles)],
    ['Modules', formatCount(summary.modules.length)],
    ['Build', summary.buildSystem === 'NONE' ? 'None found' : summary.buildSystem.toLowerCase()],
    ['Size', formatBytes(summary.totals.bytes)],
  ]
  return (
    <dl className="grid grid-cols-3 divide-x divide-y rounded-lg border sm:grid-cols-6 sm:divide-y-0">
      {figures.map(([label, value]) => (
        <div key={label} className="px-3 py-2.5">
          <dt className="text-[11px] text-muted-foreground">{label}</dt>
          <dd className="mt-0.5 font-mono text-[15px] font-medium capitalize tabular-nums">{value}</dd>
        </div>
      ))}
    </dl>
  )
}

function Languages({ languages, totalFiles }: { languages: InventorySummary['languages']; totalFiles: number }) {
  const rows = groupLanguages(languages, 8)
  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex h-2 overflow-hidden rounded-full bg-muted" aria-hidden="true">
        {rows.map((l, i) => (
          <div
            key={l.language}
            className={cn('h-full', l.language === 'Java' ? 'bg-primary' : 'bg-foreground')}
            style={{
              width: `${(l.files / Math.max(totalFiles, 1)) * 100}%`,
              opacity: l.language === 'Java' ? 1 : Math.max(0.12, 0.55 - i * 0.06),
            }}
          />
        ))}
      </div>
      <ul className="grid grid-cols-2 gap-x-6 gap-y-1 text-[13px] sm:grid-cols-3">
        {rows.map((l) => (
          <li key={l.language} className="flex justify-between gap-2">
            <span className={cn(l.language === 'Java' && 'font-medium')}>{l.language}</span>
            <span className="font-mono text-muted-foreground tabular-nums">{formatCount(l.files)}</span>
          </li>
        ))}
      </ul>
    </div>
  )
}

function Modules({ modules }: { modules: InventorySummary['modules'] }) {
  if (modules.length === 0) {
    return <p className="text-[13px] text-muted-foreground">No Maven or Gradle build files found.</p>
  }
  return (
    <div className="overflow-hidden rounded-lg border">
      <table className="w-full text-[13px]">
        <thead className="bg-muted/40 text-left text-[11px] text-muted-foreground">
          <tr>
            <th className="px-3 py-1.5 font-medium">Module</th>
            <th className="px-3 py-1.5 font-medium">Path</th>
            <th className="px-3 py-1.5 font-medium">Build</th>
          </tr>
        </thead>
        <tbody className="divide-y">
          {modules.map((m) => {
            const depth = m.path === '' ? 0 : m.path.split('/').length
            return (
              <tr key={m.path || '.'}>
                <td className="px-3 py-1.5 font-medium" style={{ paddingLeft: `${0.75 + depth * 0.9}rem` }}>
                  {m.name}
                </td>
                <td className="px-3 py-1.5 font-mono text-xs text-muted-foreground">{m.path || '.'}</td>
                <td className="px-3 py-1.5 text-xs text-muted-foreground">{m.buildFile.split('/').pop()}</td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}

function SourceRoots({ roots }: { roots: InventorySummary['sourceRoots'] }) {
  if (roots.length === 0) {
    return <p className="text-[13px] text-muted-foreground">No conventional source roots (src/*/java) found.</p>
  }
  return (
    <ul className="flex flex-col gap-1 font-mono text-xs">
      {roots.map((r) => (
        <li key={r.path} className="flex items-center gap-2">
          <span className="truncate">{r.path}</span>
          {r.test && <span className="rounded border px-1 text-[10px] text-muted-foreground">test</span>}
          <span className="text-muted-foreground">{r.language}</span>
        </li>
      ))}
    </ul>
  )
}

export function InventoryPanel({ detail }: { detail: SnapshotDetail }) {
  const summary = detail.summary
  if (!summary) return null
  const metrics = detail.metrics
  const limitations = [...(detail.code?.limitations ?? []), ...summary.limitations]
  return (
    <div className="flex flex-col gap-7">
      <KeyFigures summary={summary} />

      {limitations.length > 0 && (
        <div className="flex gap-2.5 rounded-lg border bg-muted/30 px-3 py-2.5 text-[13px]">
          <Info className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
          <ul className="flex flex-col gap-1 text-muted-foreground">
            {limitations.map((l) => (
              <li key={l}>{l}</li>
            ))}
          </ul>
        </div>
      )}

      {detail.code && (
        <Section title="Code structure">
          <CodePanel code={detail.code} />
        </Section>
      )}

      <h3 className="-mb-2 text-xs font-medium tracking-wide text-muted-foreground uppercase">Repository inventory</h3>

      <Section title="Languages" aside={`${formatCount(summary.totals.files)} files`}>
        <Languages languages={summary.languages} totalFiles={summary.totals.files} />
      </Section>

      <Section title="Modules" aside={summary.modules.length > 0 ? `${summary.modules.length}` : undefined}>
        <Modules modules={summary.modules} />
      </Section>

      <Section title="Source roots">
        <SourceRoots roots={summary.sourceRoots} />
      </Section>

      {(summary.skipped.count > 0 || summary.excluded.count > 0) && (
        <Section title="Not analysed">
          <div className="flex flex-col gap-2 text-[13px]">
            {summary.excluded.count > 0 && (
              <details>
                <summary className="cursor-pointer text-muted-foreground">
                  {summary.excluded.count} excluded director{summary.excluded.count === 1 ? 'y' : 'ies'} (build output,
                  dependencies, IDE)
                </summary>
                <ul className="mt-1.5 ml-4 font-mono text-xs text-muted-foreground">
                  {summary.excluded.sample.map((d) => (
                    <li key={d}>{d}/</li>
                  ))}
                </ul>
              </details>
            )}
            {summary.skipped.count > 0 && (
              <details>
                <summary className="cursor-pointer text-muted-foreground">
                  {summary.skipped.count} skipped file{summary.skipped.count === 1 ? '' : 's'} (
                  {summary.skipped.byReason.map((r) => `${r.count} ${r.reason.toLowerCase().replaceAll('_', ' ')}`).join(', ')})
                </summary>
                <ul className="mt-1.5 ml-4 font-mono text-xs text-muted-foreground">
                  {summary.skipped.sample.map((f) => (
                    <li key={f.path}>
                      {f.path} <span className="opacity-70">· {f.reason.toLowerCase().replaceAll('_', ' ')}</span>
                    </li>
                  ))}
                </ul>
              </details>
            )}
          </div>
        </Section>
      )}

      {metrics && (
        <Section title="Timings">
          <dl className="flex flex-wrap gap-x-6 gap-y-1 text-[13px]">
            {(
              [
                ['Fetch', metrics.fetchMs],
                ['Extract', metrics.extractMs],
                ['Inventory', metrics.inventoryMs],
                ['Parse', metrics.parseMs],
                ['Resolve', metrics.resolveMs],
                ['Spring', metrics.frameworksMs],
                ['Store', metrics.persistMs],
                ['Total', metrics.totalMs],
              ] as const
            ).map(([label, ms]) => (
                <div key={label} className="flex gap-1.5">
                  <dt className="text-muted-foreground">{label}</dt>
                  <dd className="font-mono tabular-nums">{formatDuration(ms)}</dd>
                </div>
              ))}
          </dl>
        </Section>
      )}
    </div>
  )
}
