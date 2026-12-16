import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { EndpointView, FlowView, RequestShape } from '@/api/architecture'
import type { NodeSummary } from '@/api/graph'
import type { TestRunDetail } from '@/api/testing'
import { project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'
import { flowEdgePath, layoutFlow } from './flowLayout'

const handler = (id: number, name: string, line: number): NodeSummary => ({
  id,
  key: `method:com.acme.OwnerController#${name}()`,
  kind: 'METHOD',
  name,
  qualifiedName: `com.acme.OwnerController#${name}()`,
  parentId: 10,
  childCount: 0,
  test: false,
  location: { path: 'src/main/java/com/acme/OwnerController.java', startLine: line, endLine: line + 3 },
  role: null,
  layer: null,
})

const controller = { id: 10, key: 'type:com.acme.OwnerController', kind: 'CLASS', name: 'OwnerController' }

const endpoints: EndpointView[] = [
  { id: 100, httpMethod: 'GET', path: '/owners', dynamicPath: false, consumes: null, produces: null, handler: handler(11, 'list', 20), controller },
  { id: 101, httpMethod: 'GET', path: '/owners/{id}', dynamicPath: false, consumes: null, produces: null, handler: handler(12, 'get', 28), controller },
  { id: 102, httpMethod: 'DELETE', path: '/owners/{?Paths.REMOVE}', dynamicPath: true, consumes: null, produces: null, handler: handler(13, 'remove', 40), controller },
  {
    id: 103,
    httpMethod: 'GET',
    path: '/vets',
    dynamicPath: false,
    consumes: null,
    produces: 'application/json',
    handler: handler(14, 'vets', 9),
    controller: { id: 20, key: 'type:com.acme.VetController', kind: 'CLASS', name: 'VetController' },
  },
]

const flow: FlowView = {
  endpoint: endpoints[1]!,
  nodes: [
    { id: 10, key: 'type:c.OwnerController', kind: 'CLASS', name: 'OwnerController', qualifiedName: 'c.OwnerController', role: 'CONTROLLER', layer: 'web', step: 0 },
    { id: 30, key: 'type:c.OwnerService', kind: 'INTERFACE', name: 'OwnerService', qualifiedName: 'c.OwnerService', role: null, layer: null, step: 1 },
    { id: 31, key: 'type:c.OwnerServiceImpl', kind: 'CLASS', name: 'OwnerServiceImpl', qualifiedName: 'c.OwnerServiceImpl', role: 'SERVICE', layer: 'service', step: 2 },
    { id: 40, key: 'table:owners', kind: 'TABLE', name: 'owners', qualifiedName: 'owners', role: null, layer: null, step: 3 },
  ],
  edges: [
    { source: 10, target: 30, kind: 'CALLS', methods: ['find'], inferred: false },
    { source: 30, target: 31, kind: 'IMPLEMENTED_BY', methods: [], inferred: true },
    { source: 31, target: 40, kind: 'MAPS_TO', methods: [], inferred: true },
  ],
  truncated: true,
}

const requestShape = (id: number): RequestShape => ({
  endpoint: endpoints.find((e) => e.id === id)!,
  parameters: [
    { name: 'id', in: 'PATH', type: 'long', required: true, defaultValue: null, javaName: 'id' },
    { name: 'query', in: 'QUERY', type: 'String', required: false, defaultValue: null, javaName: 'q' },
    { name: 'limit', in: 'QUERY', type: 'int', required: false, defaultValue: '20', javaName: 'limit' },
  ],
  body: {
    type: 'OwnerPatch',
    typeNode: { id: 50, key: 'type:com.acme.OwnerPatch', kind: 'RECORD', name: 'OwnerPatch' },
    required: true,
    fieldsKnown: true,
    fields: [
      { name: 'name', type: 'String', required: true },
      { name: 'city', type: 'String', required: false },
    ],
  },
  notes: ["Parameter 'extra' accepts any query parameter."],
})

function backend(list: EndpointView[] = endpoints, testRuns: TestRunDetail[] = []) {
  const flowSteps: number[] = []
  server.use(
    http.get('*/api/v1/snapshots/:id/test-runs', () => HttpResponse.json(testRuns.map((t) => t.run))),
    http.get('*/api/v1/snapshots/:id/test-runs/:runId', ({ params }) =>
      HttpResponse.json(testRuns.find((t) => t.run.id === params.runId)),
    ),
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.get('*/api/v1/snapshots/:id/endpoints', () => HttpResponse.json(list)),
    http.get('*/api/v1/snapshots/:id/endpoints/:endpointId/flow', ({ request }) => {
      flowSteps.push(Number(new URL(request.url).searchParams.get('steps')))
      return HttpResponse.json(flow)
    }),
    http.get('*/api/v1/snapshots/:id/endpoints/:endpointId/request', ({ params }) =>
      HttpResponse.json(requestShape(Number(params.endpointId))),
    ),
  )
  return flowSteps
}

describe('API explorer', () => {
  it('lists endpoints grouped by controller and filters them', async () => {
    backend()
    renderRoute(`/p/${PROJECT_ID}/api`)
    const nav = await screen.findByRole('navigation', { name: 'Endpoints' })
    const owners = within(nav).getByRole('region', { name: 'OwnerController' })
    expect(within(owners).getAllByRole('button').map((b) => b.textContent)).toEqual([
      'GET/owners',
      'GET/owners/{id}',
      'DELETE/owners/{?Paths.REMOVE}',
    ])
    expect(within(nav).getByRole('region', { name: 'VetController' })).toBeInTheDocument()

    await userEvent.setup().type(within(nav).getByRole('textbox', { name: 'Filter endpoints' }), 'vet')
    expect(within(nav).queryByRole('region', { name: 'OwnerController' })).not.toBeInTheDocument()
    expect(within(nav).getByText('1 / 4')).toBeInTheDocument()
  })

  it('shows the handler, its request and the request flow', async () => {
    const steps = backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/api`)
    const user = userEvent.setup()
    await user.click(await screen.findByRole('button', { name: /\/owners\/\{id\}/ }))

    expect(router.state.location.search).toContain('endpoint=101')
    const detail = await screen.findByRole('article', { name: 'GET /owners/{id}' })
    expect(within(detail).getByText('OwnerController.get()')).toBeInTheDocument()
    expect(within(detail).getByText('OwnerController.java:28')).toBeInTheDocument()
    expect(within(detail).getByRole('link', { name: /Open in explorer/ })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/explorer?snapshot=${SNAPSHOT_ID}&node=12`,
    )

    const params = await within(detail).findByRole('table', { name: 'Request parameters' })
    expect(
      within(params)
        .getAllByRole('row')
        .slice(1)
        .map((r) => r.textContent),
    ).toEqual(['idpathlongrequired', 'query← qqueryStringoptional', 'limitqueryintoptional · default 20'])
    const body = within(detail).getByRole('region', { name: 'Request body' })
    expect(within(body).getByRole('link', { name: 'OwnerPatch' })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/explorer?snapshot=${SNAPSHOT_ID}&node=50`,
    )
    expect(within(body).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['nameStringrequired', 'cityString'])
    expect(within(detail).getByRole('list', { name: 'Request notes' })).toHaveTextContent('accepts any query parameter')

    expect(await within(detail).findByRole('link', { name: 'OwnerServiceImpl, service: open in explorer' })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/explorer?snapshot=${SNAPSHOT_ID}&node=31`,
    )
    expect(within(detail).getByLabelText('Table owners')).toBeInTheDocument() // tables are not linked
    expect(within(detail).getAllByTestId('flow-edge').map((e) => e.getAttribute('data-kind'))).toEqual([
      'CALLS',
      'IMPLEMENTED_BY',
      'MAPS_TO',
    ])

    await user.click(within(detail).getByRole('button', { name: 'Show up to 12 steps' }))
    expect(steps).toEqual([6, 12])
  })

  it('shows the endpoint\'s result in the latest endpoint test', async () => {
    const runId = '9a0b1c2d-4444-4e5f-8a8b-0123456789ab'
    backend(endpoints, [
      {
        run: {
          id: runId,
          projectId: PROJECT_ID,
          snapshotId: SNAPSHOT_ID,
          target: 'http://localhost:8080',
          includeWrites: false,
          withAuth: false,
          status: 'COMPLETED',
          total: 1,
          completed: 1,
          counts: { FAILED: 1 },
          errorMessage: null,
          startedAt: '2026-12-16T10:00:00Z',
          finishedAt: '2026-12-16T10:00:01Z',
        },
        results: [
          {
            id: 1,
            endpointId: 101,
            httpMethod: 'GET',
            path: '/owners/{id}',
            url: '/owners/1',
            outcome: 'FAILED',
            statusCode: 500,
            durationMillis: 31,
            message: 'Server error (500).',
            requestBody: null,
            responseType: null,
            responseExcerpt: null,
          },
        ],
      },
    ])
    renderRoute(`/p/${PROJECT_ID}/api?endpoint=101`)
    const last = await screen.findByLabelText('Last endpoint test')
    expect(last).toHaveTextContent('FailedServer error (500).31 ms')
    expect(within(last).getByRole('link', { name: 'See run' })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/tests?snapshot=${SNAPSHOT_ID}&run=${runId}`,
    )
  })

  it('warns about paths that are not compile-time constants', async () => {
    backend()
    renderRoute(`/p/${PROJECT_ID}/api?endpoint=102`)
    expect(await screen.findByRole('note')).toHaveTextContent('not a compile-time constant')
  })

  it('explains when no endpoints were found', async () => {
    backend([])
    renderRoute(`/p/${PROJECT_ID}/api`)
    expect(await screen.findByText('No HTTP endpoints found')).toBeInTheDocument()
  })
})

describe('flow layout', () => {
  it('places steps in columns and centres short columns', () => {
    const layout = layoutFlow({
      ...flow,
      nodes: [flow.nodes[0]!, { ...flow.nodes[1]!, step: 1 }, { ...flow.nodes[2]!, step: 1 }],
    })
    const a = layout.nodes.get(10)!
    const b = layout.nodes.get(30)!
    const c = layout.nodes.get(31)!
    expect(b.x).toBe(c.x)
    expect(b.x).toBeGreaterThan(a.x)
    expect(a.y).toBeCloseTo((b.y + c.y) / 2) // the single controller sits between its two callees
  })

  it('loops back-edges underneath instead of crossing nodes', () => {
    const forward = flowEdgePath({ id: 1, x: 0, y: 0 }, { id: 2, x: 300, y: 0 })
    const back = flowEdgePath({ id: 2, x: 300, y: 0 }, { id: 1, x: 0, y: 0 })
    expect(forward.startsWith('M 196 23')).toBe(true)
    expect(back).toMatch(/^M 398 46 C 398 82/)
  })

  it('arcs edges within a column out to the right', () => {
    const path = flowEdgePath({ id: 1, x: 0, y: 128 }, { id: 2, x: 0, y: 0 })
    expect(path.startsWith('M 196 151 C')).toBe(true)
    expect(path.endsWith('196 23')).toBe(true)
  })
})
