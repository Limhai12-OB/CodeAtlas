import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { ProjectSummary } from '@/api/projects'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

const project: ProjectSummary = {
  id: '0d7f2a9e-2222-4c4d-8e8f-abcdefabcdef',
  name: 'petclinic',
  description: null,
  sourceType: 'GITHUB',
  repositoryUrl: 'https://github.com/spring-projects/spring-petclinic',
  defaultBranch: 'main',
  createdAt: '2026-11-01T10:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
}

function signedIn(projects: ProjectSummary[]) {
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects', () => HttpResponse.json(projects)),
  )
}

describe('projects', () => {
  it('shows an honest empty state with import disabled until M2', async () => {
    signedIn([])
    renderRoute('/')
    expect(await screen.findByText('No projects yet')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /import repository/i })).toBeDisabled()
  })

  it('lists projects and opens the project workspace', async () => {
    signedIn([project])
    const { router } = renderRoute('/')
    const user = userEvent.setup()

    await user.click(await screen.findByRole('link', { name: /petclinic/ }))

    expect(router.state.location.pathname).toBe(`/p/${project.id}/overview`)
    expect(await screen.findByRole('navigation', { name: 'Project sections' })).toBeInTheDocument()
    expect(screen.getByText(/planned for M7/)).toBeInTheDocument()
  })

  it('reports unknown projects instead of rendering an empty workspace', async () => {
    signedIn([project])
    renderRoute('/p/does-not-exist/explorer')
    expect(await screen.findByText('Project not found')).toBeInTheDocument()
  })

  it('sends the user to login when the session expires', async () => {
    server.use(
      http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser), { once: true }),
      http.get('*/api/v1/projects', () => new HttpResponse(null, { status: 401 })),
    )
    const { router } = renderRoute('/')
    expect(await screen.findByRole('heading', { name: 'Sign in to CodeAtlas' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
  })
})
