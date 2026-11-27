import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError, postLogout, unwrap, type Schemas } from './http'

export type User = Schemas['UserResponse']

export const meQueryKey = ['auth', 'me'] as const

/** Current user, or `null` when there is no authenticated session. */
export function useMe() {
  return useQuery({
    queryKey: meQueryKey,
    queryFn: async (): Promise<User | null> => {
      const { data, response } = await api.GET('/api/v1/auth/me')
      if (response.status === 401) return null
      if (!response.ok || !data) throw new ApiError(response.status, null)
      return data
    },
    staleTime: 5 * 60_000,
    retry: false,
  })
}

export function useLogin() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: Schemas['LoginRequest']) => unwrap(api.POST('/api/v1/auth/login', { body })),
    onSuccess: (user) => {
      // Never let one user's cached data survive into another user's session.
      queryClient.removeQueries()
      queryClient.setQueryData(meQueryKey, user)
    },
  })
}

export function useRegister() {
  const login = useLogin()
  return useMutation({
    mutationFn: async (body: Schemas['RegisterRequest']) => {
      await unwrap(api.POST('/api/v1/auth/register', { body }))
      return login.mutateAsync({ email: body.email, password: body.password })
    },
  })
}

export function useLogout() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: postLogout,
    onSettled: () => {
      queryClient.removeQueries()
      queryClient.setQueryData(meQueryKey, null)
    },
  })
}

/** Only allow same-app relative redirects after login (prevents open redirects via `?next=`). */
export function safeNext(next: string | null): string {
  if (!next || !next.startsWith('/') || next.startsWith('//') || next.startsWith('/\\')) return '/'
  return next
}
