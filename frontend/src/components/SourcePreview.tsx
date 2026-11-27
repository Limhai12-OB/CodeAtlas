import { lazy, Suspense } from 'react'
import { useFileContent } from '@/api/graph'
import { ErrorState, Spinner } from '@/components/StatusViews'

// CodeMirror is large; pages that show source only now and then load it on demand.
const CodeView = lazy(() => import('./CodeView').then((m) => ({ default: m.CodeView })))

const CONTEXT = 8

/** A few lines of stored source around {@code line}, with that line highlighted. */
export function SourcePreview({ snapshotId, path, line }: { snapshotId: string; path: string; line: number }) {
  const from = Math.max(1, line - CONTEXT)
  const content = useFileContent(snapshotId, path, from, line + CONTEXT)
  return (
    <figure className="overflow-hidden rounded-md border" aria-label={`Source ${path}:${line}`}>
      <figcaption className="border-b bg-muted/40 px-2.5 py-1 font-mono text-[11px] text-muted-foreground">
        {path}:{line}
      </figcaption>
      {content.isPending ? (
        <div className="p-3">
          <Spinner />
        </div>
      ) : content.isError ? (
        <ErrorState message={content.error.message} onRetry={() => content.refetch()} />
      ) : (
        <Suspense fallback={<pre className="p-3 text-xs text-muted-foreground">Loading editor…</pre>}>
          <CodeView text={content.data.text} language={content.data.language} firstLine={content.data.startLine} highlighted={[line]} scrollTo={line} />
        </Suspense>
      )}
    </figure>
  )
}
