import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { safeNext } from '@/api/auth'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

describe('authentication', () => {
  it('redirects anonymous users to login, preserving the target', async () => {
    const { router } = renderRoute('/settings')
    expect(await screen.findByRole('heading', { name: 'Sign in to CodeAtlas' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
    expect(router.state.location.search).toBe('?next=%2Fsettings')
  })

  it('logs in with a CSRF token and lands on the project list', async () => {
    let loggedIn = false
    let csrfHeader: string | null = null
    server.use(
      http.post('*/api/v1/auth/login', async ({ request }) => {
        csrfHeader = request.headers.get('X-CSRF-TOKEN')
        expect(await request.json()).toEqual({ email: testUser.email, password: 'correct-horse-battery' })
        loggedIn = true
        return HttpResponse.json(testUser)
      }),
      http.get('*/api/v1/auth/me', () =>
        loggedIn ? HttpResponse.json(testUser) : new HttpResponse(null, { status: 401 }),
      ),
    )

    renderRoute('/login')
    const user = userEvent.setup()
    await user.type(await screen.findByLabelText('Email'), testUser.email)
    await user.type(screen.getByLabelText('Password'), 'correct-horse-battery')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('heading', { name: 'Projects' })).toBeInTheDocument()
    expect(await screen.findByText('No projects yet')).toBeInTheDocument()
    expect(csrfHeader).toBe('token-1')
  })

  it('shows the server problem detail on bad credentials', async () => {
    server.use(
      http.post('*/api/v1/auth/login', () =>
        HttpResponse.json(
          { type: 'urn:codeatlas:problem:invalid-credentials', status: 401, detail: 'Invalid email or password' },
          { status: 401, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    )

    renderRoute('/login')
    const user = userEvent.setup()
    await user.type(await screen.findByLabelText('Email'), 'x@example.test')
    await user.type(screen.getByLabelText('Password'), 'nope-nope-nope')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password')
  })

  it('signs out and returns to login', async () => {
    let loggedIn = true
    server.use(
      http.get('*/api/v1/auth/me', () =>
        loggedIn ? HttpResponse.json(testUser) : new HttpResponse(null, { status: 401 }),
      ),
      http.post('*/api/v1/auth/logout', () => {
        loggedIn = false
        return new HttpResponse(null, { status: 204 })
      }),
    )

    const { router } = renderRoute('/')
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: 'Account menu' }))
    await user.click(await screen.findByRole('menuitem', { name: /sign out/i }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
  })
})

describe('safeNext', () => {
  it.each([
    [null, '/'],
    ['/p/123/explorer', '/p/123/explorer'],
    ['//evil.example', '/'],
    ['/\\evil.example', '/'],
    ['https://evil.example', '/'],
  ])('%s → %s', (input, expected) => {
    expect(safeNext(input)).toBe(expected)
  })
})
