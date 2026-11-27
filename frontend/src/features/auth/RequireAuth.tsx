import { Navigate, Outlet, useLocation } from 'react-router'
import { useMe } from '@/api/auth'
import { ErrorState, FullScreenSpinner } from '@/components/StatusViews'

export function RequireAuth() {
  const me = useMe()
  const location = useLocation()

  if (me.isPending) return <FullScreenSpinner />
  if (me.isError) {
    return (
      <ErrorState title="Can't reach the CodeAtlas server" message={me.error.message} onRetry={() => me.refetch()} />
    )
  }
  if (!me.data) {
    const next = location.pathname + location.search
    return <Navigate to={next === '/' ? '/login' : `/login?next=${encodeURIComponent(next)}`} replace />
  }
  return <Outlet />
}
