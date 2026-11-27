import type { LucideIcon } from 'lucide-react'
import type { ReactNode } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import { useAnalysisHistory, type SnapshotView } from '@/api/analyses'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'

interface Props {
  icon: LucideIcon
  /** What the page shows, completing "The … shows … of a completed analysis." */
  emptyText: string
  children: (snapshot: SnapshotView, completed: SnapshotView[]) => ReactNode
}

/**
 * Resolves the snapshot a page works on: `?snapshot=` when it names a completed analysis, otherwise the
 * latest completed one. Shows loading, error and "nothing analysed yet" states.
 */
export function SnapshotGate({ icon: Icon, emptyText, children }: Props) {
  const { projectId } = useParams()
  const history = useAnalysisHistory(projectId!)
  const [search] = useSearchParams()

  if (history.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (history.isError) return <ErrorState message={history.error.message} onRetry={() => history.refetch()} />

  const completed = history.data.filter((s) => s.status === 'COMPLETED')
  const snapshot = completed.find((s) => s.id === search.get('snapshot')) ?? completed[0]
  if (!snapshot) {
    return (
      <div className="flex h-full flex-col items-center justify-center gap-3 px-6 text-center">
        <Icon className="size-6 text-muted-foreground" aria-hidden="true" />
        <p className="font-medium">No completed analysis yet</p>
        <p className="max-w-sm text-muted-foreground">{emptyText}</p>
        <Button asChild size="sm" variant="outline">
          <Link to={`/p/${projectId}/history`}>Go to Analysis History</Link>
        </Button>
      </div>
    )
  }
  return <>{children(snapshot, completed)}</>
}
