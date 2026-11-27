import { QueryCache, QueryClient } from '@tanstack/react-query'
import { meQueryKey } from '@/api/auth'
import { ApiError } from '@/api/http'

export function createQueryClient() {
  const client: QueryClient = new QueryClient({
    queryCache: new QueryCache({
      // A 401 on any query means the session ended: drop the user so RequireAuth sends them to login.
      // (useMe itself maps 401 to `null` instead of throwing, so it never loops through here.)
      onError: (error) => {
        if (error instanceof ApiError && error.status === 401) {
          client.setQueryData(meQueryKey, null)
        }
      },
    }),
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        refetchOnWindowFocus: false,
        retry: (count, error) => !(error instanceof ApiError && error.status < 500) && count < 2,
      },
    },
  })
  return client
}
