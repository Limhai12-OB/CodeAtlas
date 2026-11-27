import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import type { Schemas } from '@/api/http'

export const testUser: Schemas['UserResponse'] = {
  id: '6f1c2c3e-1111-4a5b-9c0d-0123456789ab',
  email: 'dev@example.test',
  displayName: 'Dev User',
}

let tokenCounter = 0

/** Default handlers: anonymous session, a fresh CSRF token per fetch. Tests override as needed. */
export const handlers = [
  http.get('*/api/v1/auth/csrf', () =>
    HttpResponse.json({ headerName: 'X-CSRF-TOKEN', token: `token-${++tokenCounter}` }),
  ),
  http.get('*/api/v1/auth/me', () => new HttpResponse(null, { status: 401 })),
  http.get('*/api/v1/projects', () => HttpResponse.json([])),
]

export const server = setupServer(...handlers)

export function resetTokenCounter() {
  tokenCounter = 0
}
