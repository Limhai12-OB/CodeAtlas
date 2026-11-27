import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { server, testUser } from '@/test/server'
import { api, ApiError, unwrap } from './http'

describe('api client', () => {
  it('reuses the CSRF token until login rotates the session', async () => {
    const seen: (string | null)[] = []
    server.use(
      http.post('*/api/v1/auth/register', ({ request }) => {
        seen.push(request.headers.get('X-CSRF-TOKEN'))
        return HttpResponse.json(testUser, { status: 201 })
      }),
      http.post('*/api/v1/auth/login', ({ request }) => {
        seen.push(request.headers.get('X-CSRF-TOKEN'))
        return HttpResponse.json(testUser)
      }),
    )
    const body = { email: testUser.email, password: 'correct-horse-battery', displayName: 'Dev' }

    await api.POST('/api/v1/auth/register', { body })
    await api.POST('/api/v1/auth/login', { body })
    await api.POST('/api/v1/auth/register', { body })

    expect(seen).toEqual(['token-1', 'token-1', 'token-2'])
  })

  it('does not attach CSRF tokens to safe requests', async () => {
    let header: string | null = 'unset'
    server.use(
      http.get('*/api/v1/projects', ({ request }) => {
        header = request.headers.get('X-CSRF-TOKEN')
        return HttpResponse.json([])
      }),
    )
    await api.GET('/api/v1/projects')
    expect(header).toBeNull()
  })

  it('unwrap throws ApiError with problem details', async () => {
    server.use(
      http.get('*/api/v1/projects', () =>
        HttpResponse.json({ status: 500, detail: 'Unexpected server error' }, { status: 500 }),
      ),
    )
    const error = await unwrap(api.GET('/api/v1/projects')).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(500)
    expect((error as ApiError).message).toBe('Unexpected server error')
  })
})
