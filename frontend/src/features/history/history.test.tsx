import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { SnapshotView } from '@/api/analyses'
import { detail, FakeEventSource, project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

function backend(runs: SnapshotView[], projectOverrides = {}) {
  let current = runs
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project(projectOverrides))),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json(current)),
    http.get('*/api/v1/snapshots/:id', ({ params }) =>
      HttpResponse.json(detail(current.find((r) => r.id === params.id) ?? current[0]!)),
    ),
  )
  return { set: (next: SnapshotView[]) => (current = next) }
}

const running = snapshot({
  status: 'RUNNING',
  commitSha: null,
  finishedAt: null,
  progress: { stage: 'EXTRACT', done: 400, total: -1, message: 'Extracted 400 entries' },
})

describe('analysis history', () => {
  beforeEach(() => {
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  })
  afterEach(() => vi.unstubAllGlobals())

  it('shows the inventory of a completed analysis', async () => {
    backend([snapshot()])
    renderRoute(`/p/${PROJECT_ID}/history`)

    expect(await screen.findByText('Java sources')).toBeInTheDocument()
    const figures = screen.getByText('Files').closest('dl')!
    expect(within(figures).getByText('132')).toBeInTheDocument()
    expect(within(figures).getByText('30')).toBeInTheDocument()
    expect(screen.getAllByText('main @ 3aae6cc').length).toBeGreaterThan(0)
    expect(screen.getByText('src/test/java')).toBeInTheDocument()
  })

  it('shows the code structure with resolution statistics and diagnostics', async () => {
    backend([snapshot()])
    renderRoute(`/p/${PROJECT_ID}/history`)

    const figures = await screen.findByLabelText('Code structure')
    expect(within(figures).getByText('44')).toBeInTheDocument() // 41 classes + 3 interfaces
    expect(within(figures).getByText('232')).toBeInTheDocument() // methods + constructors
    expect(screen.getByRole('img', { name: 'Call sites: 99.8% classified' })).toBeInTheDocument()
    expect(screen.getByText('Owner')).toBeInTheDocument()
    expect(screen.getByText('12 in · 3 out')).toBeInTheDocument()
    expect(screen.getByText('value.getId()')).toBeInTheDocument()
    expect(screen.getByText(/not stored or browsable yet/)).toBeInTheDocument()
  })

  it('shows live stage progress and applies server-sent updates until completion', async () => {
    const api = backend([running])
    renderRoute(`/p/${PROJECT_ID}/history`)

    const stages = await screen.findByRole('list', { name: 'Analysis stages' })
    expect(within(stages).getByText('Extract archive').closest('li')).toHaveAttribute('aria-current', 'step')
    expect(screen.getByText('Extracted 400 entries')).toBeInTheDocument()

    await waitFor(() => expect(FakeEventSource.instances).toHaveLength(1))
    const source = FakeEventSource.instances[0]!
    expect(source.url).toBe(`/api/v1/snapshots/${SNAPSHOT_ID}/events`)

    act(() =>
      source.emit('snapshot', { ...running, progress: { stage: 'INVENTORY', done: 900, total: -1, message: 'Scanned 900 files' } }),
    )
    expect(await screen.findByText('Scanned 900 files')).toBeInTheDocument()

    const done = snapshot()
    api.set([done])
    act(() => source.emit('snapshot', done))

    expect(await screen.findByText('Java sources')).toBeInTheDocument()
    expect(source.closed).toBe(true)
  })

  it('cancels a running analysis', async () => {
    backend([running])
    let cancelled = false
    server.use(
      http.post('*/api/v1/snapshots/:id/cancel', () => {
        cancelled = true
        return HttpResponse.json({ ...running, cancelRequested: true }, { status: 202 })
      }),
    )
    renderRoute(`/p/${PROJECT_ID}/history`)
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: /cancel/i }))

    expect(await screen.findByRole('button', { name: /cancelling/i })).toBeDisabled()
    expect(cancelled).toBe(true)
  })

  it('explains why an analysis failed', async () => {
    backend([
      snapshot({
        status: 'FAILED',
        commitSha: null,
        errorMessage: "Archive rejected: entry '../evil.txt' escapes the extraction directory",
      }),
    ])
    renderRoute(`/p/${PROJECT_ID}/history`)
    expect(await screen.findByRole('alert')).toHaveTextContent('escapes the extraction directory')
  })

  it('starts a new analysis of the default branch', async () => {
    const api = backend([snapshot()], { defaultBranch: 'develop' })
    server.use(
      http.post('*/api/v1/projects/:id/analyses', () => {
        api.set([snapshot({ id: 'new-run', status: 'QUEUED', commitSha: null }), snapshot()])
        return HttpResponse.json({ projectId: PROJECT_ID, snapshotId: 'new-run' }, { status: 202 })
      }),
    )
    const { router } = renderRoute(`/p/${PROJECT_ID}/history`)
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Analyse develop' }))

    await waitFor(() => expect(router.state.location.search).toBe('?run=new-run'))
    expect(await screen.findByText('Waiting for a worker…')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Analyse develop' })).toBeDisabled()
  })

  it('offers a new upload instead of re-analysis for ZIP projects', async () => {
    backend([snapshot({ ref: null, commitSha: null, sourceLabel: 'shop.zip', stages: ['EXTRACT', 'INVENTORY'] })], {
      sourceType: 'ZIP',
      repositoryUrl: null,
    })
    renderRoute(`/p/${PROJECT_ID}/history`)
    expect(await screen.findByRole('button', { name: /upload new archive/i })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^analyse/i })).not.toBeInTheDocument()
  })
})

describe('project settings', () => {
  it('renames the project and deletes it after confirmation', async () => {
    let renamed: unknown
    let deleted = false
    server.use(
      http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
      http.get('*/api/v1/projects', () => HttpResponse.json([])),
      http.get('*/api/v1/ingestion/capabilities', () =>
        HttpResponse.json({ localImportEnabled: false, maxArchiveBytes: 1, privateGitHubRepositories: false }),
      ),
      http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
      http.patch('*/api/v1/projects/:id', async ({ request }) => {
        renamed = await request.json()
        return HttpResponse.json(project({ name: 'Pet Clinic', updatedAt: '2026-11-28T10:00:00Z' }))
      }),
      http.delete('*/api/v1/projects/:id', () => {
        deleted = true
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router } = renderRoute(`/p/${PROJECT_ID}/settings`)
    const user = userEvent.setup()

    const name = await screen.findByLabelText('Name')
    await user.clear(name)
    await user.type(name, 'Pet Clinic')
    await user.click(screen.getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(renamed).toEqual({ name: 'Pet Clinic', description: '', defaultBranch: '' }))

    await user.click(screen.getByRole('button', { name: 'Delete project' }))
    const dialog = await screen.findByRole('alertdialog')
    expect(deleted).toBe(false)
    await user.click(within(dialog).getByRole('button', { name: 'Delete project' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(deleted).toBe(true)
  })
})
