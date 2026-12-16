import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeAll, describe, expect, it } from 'vitest'
import type { TestResultView, TestRunDetail, TestRunView } from '@/api/testing'
import { project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

const TARGET = 'http://host.docker.internal:8080'
const RUN_ID = '9a0b1c2d-4444-4e5f-8a8b-0123456789ab'

const counts = (c: Partial<Record<TestResultView['outcome'], number>>) => ({
  PASSED: 0,
  WARNING: 0,
  FAILED: 0,
  ERROR: 0,
  NEEDS_AUTH: 0,
  INCONCLUSIVE: 0,
  SKIPPED: 0,
  ...c,
})

const run = (overrides: Partial<TestRunView> = {}): TestRunView => ({
  id: RUN_ID,
  projectId: PROJECT_ID,
  snapshotId: SNAPSHOT_ID,
  target: TARGET,
  includeWrites: false,
  withAuth: true,
  status: 'COMPLETED',
  total: 3,
  completed: 3,
  counts: counts({ PASSED: 1, FAILED: 1, SKIPPED: 1 }),
  errorMessage: null,
  startedAt: '2026-12-16T10:00:00Z',
  finishedAt: '2026-12-16T10:00:02Z',
  ...overrides,
})

const result = (id: number, overrides: Partial<TestResultView>): TestResultView => ({
  id,
  endpointId: 100 + id,
  httpMethod: 'GET',
  path: '/owners',
  url: '/owners',
  outcome: 'PASSED',
  statusCode: 200,
  durationMillis: 12,
  message: 'OK (200).',
  requestBody: null,
  responseType: 'application/json',
  responseExcerpt: '[{"id":1}]',
  ...overrides,
})

const results: TestResultView[] = [
  result(1, {}),
  result(2, {
    path: '/owners/ping',
    url: '/owners/ping',
    outcome: 'FAILED',
    statusCode: 500,
    message: 'Server error (500).',
    responseExcerpt: '{"error":"boom"}',
  }),
  result(3, {
    httpMethod: 'POST',
    url: null,
    outcome: 'SKIPPED',
    statusCode: null,
    durationMillis: null,
    message: 'Write request: turn on write requests to send it.',
    responseType: null,
    responseExcerpt: null,
  }),
]

/** A fake backend whose run moves from RUNNING to COMPLETED after the first poll of its detail. */
function backend(options: { enabled?: boolean; startStatus?: number } = {}) {
  const started: unknown[] = []
  let runs: TestRunView[] = []
  let polls = 0
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.get('*/api/v1/testing/targets', () =>
      HttpResponse.json(options.enabled === false ? { enabled: false, targets: [] } : { enabled: true, targets: [TARGET] }),
    ),
    http.get('*/api/v1/snapshots/:id/test-runs', () => HttpResponse.json(runs)),
    http.post('*/api/v1/snapshots/:id/test-runs', async ({ request }) => {
      started.push(await request.json())
      if (options.startStatus) {
        return HttpResponse.json(
          { title: 'Conflict', status: options.startStatus, detail: 'An endpoint test of this project is already running.' },
          { status: options.startStatus },
        )
      }
      runs = [run({ status: 'RUNNING', completed: 1, counts: counts({ PASSED: 1 }), finishedAt: null })]
      return HttpResponse.json(runs[0], { status: 202 })
    }),
    http.get('*/api/v1/snapshots/:id/test-runs/:runId', () => {
      polls++
      if (polls === 1) {
        return HttpResponse.json({ run: runs[0]!, results: results.slice(0, 1) } satisfies TestRunDetail)
      }
      runs = [run()]
      return HttpResponse.json({ run: runs[0]!, results } satisfies TestRunDetail)
    }),
  )
  return started
}

describe('endpoint tests', () => {
  // Radix's checkbox measures itself; jsdom has no ResizeObserver.
  beforeAll(() => {
    globalThis.ResizeObserver ??= class {
      observe() {}
      unobserve() {}
      disconnect() {}
    } as unknown as typeof ResizeObserver
  })

  it('explains how to enable tests when the server allows no target', async () => {
    backend({ enabled: false })
    renderRoute(`/p/${PROJECT_ID}/tests`)
    expect(await screen.findByRole('note')).toHaveTextContent('CODEATLAS_TESTING_TARGETS')
    expect(screen.queryByRole('button', { name: /Test Endpoints/ })).not.toBeInTheDocument()
  })

  it('starts a read-only run, follows its progress and shows graded results', async () => {
    const started = backend()
    renderRoute(`/p/${PROJECT_ID}/tests`)
    const user = userEvent.setup()

    const form = await screen.findByRole('form', { name: 'Start endpoint test' })
    expect(within(form).getByRole('combobox', { name: 'Target' })).toHaveValue(TARGET)
    await user.type(within(form).getByLabelText('Header value'), 'Bearer s3cret')
    await user.click(within(form).getByRole('button', { name: 'Test Endpoints' }))

    await waitFor(() => expect(started).toHaveLength(1))
    expect(started[0]).toEqual({
      target: TARGET,
      includeWrites: false,
      authHeader: { name: 'Authorization', value: 'Bearer s3cret' },
    })
    expect(within(form).getByLabelText('Header value')).toHaveValue('') // not kept once sent

    const panel = await screen.findByRole('region', { name: 'Test run' })
    expect(await within(panel).findByRole('progressbar', { name: 'Progress' })).toBeInTheDocument()
    expect(within(form).getByRole('button', { name: 'Test Endpoints' })).toBeDisabled() // one run at a time

    await waitFor(() => expect(within(panel).getByRole('status')).toHaveTextContent('Completed'), { timeout: 4000 })
    const table = within(panel).getByRole('table', { name: 'Results' })
    expect(
      within(table)
        .getAllByRole('row')
        .slice(1)
        .map((r) => r.textContent),
    ).toEqual([
      'PassedGET/owners20012 msOK (200).',
      'FailedGET/owners/ping50012 msServer error (500).',
      'SkippedPOST/owners––Write request: turn on write requests to send it.',
    ])
    expect(within(panel).getByText('with auth header', { exact: false })).toBeInTheDocument()

    // Filter by outcome, then open a result.
    await user.click(within(panel).getByRole('button', { name: /Failed/ }))
    expect(within(table).getAllByRole('row')).toHaveLength(2)
    await user.click(within(table).getByRole('button', { name: 'Details of GET /owners/ping' }))
    const details = within(table).getByRole('group', { name: 'Request and response of GET /owners/ping' })
    expect(details).toHaveTextContent('GET /owners/ping')
    expect(details).toHaveTextContent('{"error":"boom"}')
    expect(within(details).getByRole('link', { name: /Open in API Explorer/ })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/api?snapshot=${SNAPSHOT_ID}&endpoint=102`,
    )
  })

  it('tidies a pasted header value and warns about an unknown scheme', async () => {
    const started = backend()
    renderRoute(`/p/${PROJECT_ID}/tests`)
    const user = userEvent.setup()

    const form = await screen.findByRole('form', { name: 'Start endpoint test' })
    const field = within(form).getByLabelText('Header value')
    await user.type(field, 'Baerer t0ken')
    expect(within(form).getByText('“Baerer” is not a known auth scheme.')).toBeInTheDocument()

    await user.clear(field)
    await user.type(field, '  Bearer Bearer t0ken ')
    expect(within(form).queryByText(/not a known auth scheme/)).not.toBeInTheDocument()
    expect(within(form).getByText('Will be sent tidied: trimmed spaces, removed a repeated “Bearer”.')).toBeInTheDocument()

    await user.click(within(form).getByRole('button', { name: 'Test Endpoints' }))
    await waitFor(() => expect(started).toHaveLength(1))
    expect(started[0]).toMatchObject({ authHeader: { name: 'Authorization', value: 'Bearer t0ken' } })
  })

  it('says so when the target rejected the auth header', async () => {
    backend()
    const rejected = [
      result(1, { outcome: 'NEEDS_AUTH', statusCode: 401, message: 'Unauthorized (401).' }),
      result(2, { path: '/owners/ping', outcome: 'NEEDS_AUTH', statusCode: 401, message: 'Unauthorized (401).' }),
      result(3, { path: '/public', outcome: 'PASSED' }),
    ]
    let withAuth = true
    const detail = (): TestRunDetail => ({
      run: run({ withAuth, counts: counts({ NEEDS_AUTH: 2, PASSED: 1 }) }),
      results: rejected,
    })
    server.use(
      http.get('*/api/v1/snapshots/:id/test-runs', () => HttpResponse.json([detail().run])),
      http.get('*/api/v1/snapshots/:id/test-runs/:runId', () => HttpResponse.json(detail())),
    )
    const { unmount } = renderRoute(`/p/${PROJECT_ID}/tests?run=${RUN_ID}`)
    const note = await screen.findByRole('note', { name: 'Auth header rejected' })
    expect(note).toHaveTextContent('2 of 3 answers were 401 Unauthorized')
    unmount()

    // Without a header, 401s are expected: no note.
    withAuth = false
    renderRoute(`/p/${PROJECT_ID}/tests?run=${RUN_ID}`)
    expect(await screen.findByRole('table', { name: 'Results' })).toBeInTheDocument()
    expect(screen.queryByRole('note', { name: 'Auth header rejected' })).not.toBeInTheDocument()
  })

  it('asks for confirmation before sending write requests', async () => {
    const started = backend()
    renderRoute(`/p/${PROJECT_ID}/tests`)
    const user = userEvent.setup()

    const form = await screen.findByRole('form', { name: 'Start endpoint test' })
    await user.click(within(form).getByRole('checkbox'))
    await user.click(within(form).getByRole('button', { name: 'Test Endpoints' }))

    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent(`Send write requests to ${TARGET}?`)
    expect(started).toHaveLength(0)
    await user.click(within(dialog).getByRole('button', { name: 'Send write requests' }))
    await waitFor(() => expect(started).toHaveLength(1))
    expect(started[0]).toEqual({ target: TARGET, includeWrites: true, authHeader: null })
  })

  it('shows why the server refused to start a run', async () => {
    backend({ startStatus: 409 })
    renderRoute(`/p/${PROJECT_ID}/tests`)
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: 'Test Endpoints' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('already running')
  })
})
