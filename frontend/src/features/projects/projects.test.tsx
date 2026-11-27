import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { ProjectSummary } from '@/api/projects'
import { detail, project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'
import { suggestName } from './suggestName'

function signedIn(projects: ProjectSummary[]) {
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects', () => HttpResponse.json(projects)),
    http.get('*/api/v1/ingestion/capabilities', () =>
      HttpResponse.json({ localImportEnabled: false, maxArchiveBytes: 200 * 1024 * 1024, privateGitHubRepositories: false }),
    ),
  )
}

describe('projects list', () => {
  it('shows an empty state with the import action', async () => {
    signedIn([])
    renderRoute('/')
    expect(await screen.findByText('No projects yet')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /import repository/i })).toBeEnabled()
  })

  it('shows the latest analysis status of each project', async () => {
    signedIn([
      project({
        latestAnalysis: { snapshotId: SNAPSHOT_ID, status: 'COMPLETED', commitSha: snapshot().commitSha, createdAt: '2026-11-27T10:00:00Z', finishedAt: null },
      }),
      project({ id: 'other', name: 'never-analysed' }),
    ])
    renderRoute('/')
    const row = (await screen.findByText('petclinic')).closest('a')!
    expect(within(row).getByText('Completed')).toBeInTheDocument()
    expect(within(row).getByText(/3aae6cc/)).toBeInTheDocument()
    expect(screen.getByText('Not analysed')).toBeInTheDocument()
  })

  it('reports unknown projects instead of rendering an empty workspace', async () => {
    signedIn([])
    server.use(http.get('*/api/v1/projects/:id', () => HttpResponse.json({ status: 404, detail: 'Project not found' }, { status: 404 })))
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

describe('import dialog', () => {
  it('imports a GitHub repository, starts the analysis and opens its history', async () => {
    signedIn([])
    const calls: string[] = []
    let createdBody: unknown
    server.use(
      http.post('*/api/v1/projects', async ({ request }) => {
        createdBody = await request.json()
        calls.push('create')
        return HttpResponse.json(project(), { status: 201 })
      }),
      http.post('*/api/v1/projects/:id/analyses', () => {
        calls.push('start')
        return HttpResponse.json({ projectId: PROJECT_ID, snapshotId: SNAPSHOT_ID }, { status: 202 })
      }),
      http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
      http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot({ status: 'QUEUED' })])),
      http.get('*/api/v1/snapshots/:id', () => HttpResponse.json(detail(snapshot({ status: 'QUEUED' })))),
    )
    const { router } = renderRoute('/')
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: /import repository/i }))
    await user.type(screen.getByLabelText('Repository URL'), 'https://github.com/spring-projects/spring-petclinic')
    expect(screen.getByLabelText('Project name')).toHaveValue('spring-petclinic')
    await user.click(screen.getByRole('button', { name: 'Import and analyse' }))

    await waitFor(() => expect(router.state.location.pathname).toBe(`/p/${PROJECT_ID}/history`))
    expect(calls).toEqual(['create', 'start'])
    expect(createdBody).toEqual({
      name: 'spring-petclinic',
      sourceType: 'GITHUB',
      repositoryUrl: 'https://github.com/spring-projects/spring-petclinic',
    })
  })

  it('shows server validation errors inline', async () => {
    signedIn([])
    server.use(
      http.post('*/api/v1/projects', () =>
        HttpResponse.json(
          { status: 400, detail: 'Enter a GitHub repository URL like https://github.com/owner/repository' },
          { status: 400 },
        ),
      ),
    )
    renderRoute('/')
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /import repository/i }))
    await user.type(screen.getByLabelText('Repository URL'), 'https://gitlab.com/a/b')
    await user.type(screen.getByLabelText('Project name'), 'x')
    await user.click(screen.getByRole('button', { name: 'Import and analyse' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Enter a GitHub repository URL')
  })

  it('offers server folders only when the server allows them', async () => {
    signedIn([])
    renderRoute('/')
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /import repository/i }))
    expect(screen.getByRole('tab', { name: /github/i })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /zip archive/i })).toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: /server folder/i })).not.toBeInTheDocument()
  })
})

describe('suggestName', () => {
  it.each([
    ['https://github.com/spring-projects/spring-petclinic', 'spring-petclinic'],
    ['https://github.com/acme/shop.git', 'shop'],
    ['shop-backend.zip', 'shop-backend'],
  ])('%s → %s', (input, expected) => {
    expect(suggestName(input)).toBe(expected)
  })
})
