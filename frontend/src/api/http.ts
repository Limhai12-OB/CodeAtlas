import createClient, { type Middleware } from 'openapi-fetch'
import type { components, paths } from './schema'

export type Schemas = components['schemas']

/** RFC 9457 problem details as returned by the backend. */
export interface Problem {
  type?: string
  title?: string
  status?: number
  detail?: string
}

export class ApiError extends Error {
  readonly status: number
  readonly problem: Problem | null

  constructor(status: number, problem: Problem | null) {
    super(problem?.detail ?? problem?.title ?? `Request failed (${status})`)
    this.name = 'ApiError'
    this.status = status
    this.problem = problem
  }
}

const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

const origin = () => window.location.origin

/*
 * CSRF: the token lives in the server session. We fetch it lazily before the first mutating request
 * and drop it whenever the session changes (login rotates the session id, logout destroys it) or the
 * server rejects it (403), so the next mutation picks up a fresh one.
 */
let csrf: Promise<Schemas['CsrfResponse']> | null = null

export function fetchCsrf(): Promise<Schemas['CsrfResponse']> {
  csrf ??= fetch(`${origin()}/api/v1/auth/csrf`, { credentials: 'same-origin' })
    .then(async (res) => {
      if (!res.ok) throw new ApiError(res.status, null)
      return (await res.json()) as Schemas['CsrfResponse']
    })
    .catch((err: unknown) => {
      csrf = null
      throw err
    })
  return csrf
}

export function resetCsrf() {
  csrf = null
}

export const csrfMiddleware: Middleware = {
  async onRequest({ request }) {
    if (MUTATING.has(request.method)) {
      const token = await fetchCsrf()
      request.headers.set(token.headerName, token.token)
    }
    return request
  },
  async onResponse({ request, response }) {
    if (!MUTATING.has(request.method)) return response
    const path = new URL(request.url).pathname
    if (response.status === 403 || path === '/api/v1/auth/login' || path === '/api/v1/auth/logout') {
      resetCsrf()
    }
    return response
  },
}

export const api = createClient<paths>({
  baseUrl: origin(),
  credentials: 'same-origin',
  // Resolve fetch per call (not at import time) so instrumentation/mocking installed later is honoured.
  fetch: (request) => globalThis.fetch(request),
})
api.use(csrfMiddleware)

/** Resolves to the response data or throws an {@link ApiError} carrying the problem details. */
export async function unwrap<T>(
  request: Promise<{ data?: T; error?: unknown; response: Response }>,
): Promise<T> {
  const { data, error, response } = await request
  if (!response.ok) {
    throw new ApiError(response.status, typeof error === 'object' && error !== null ? (error as Problem) : null)
  }
  return data as T
}

/** Logout is handled by a Spring Security filter, so it is not part of the generated contract. */
export async function postLogout(): Promise<void> {
  try {
    const token = await fetchCsrf()
    await fetch(`${origin()}/api/v1/auth/logout`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { [token.headerName]: token.token },
    })
  } finally {
    resetCsrf()
  }
}
