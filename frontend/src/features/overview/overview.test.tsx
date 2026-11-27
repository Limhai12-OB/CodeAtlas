import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Report } from '@/api/insights'
import { project, PROJECT_ID, SHA, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

const report: Report = {
  header: { projectName: 'petclinic', snapshotId: SNAPSHOT_ID, ref: 'main', commitSha: SHA, sourceLabel: null, engineVersion: '0.1.0', analysedAt: '2026-11-28T10:00:00Z' },
  figures: [
    { label: 'Production types', value: '1,600' },
    { label: 'HTTP endpoints', value: '17' },
  ],
  modules: [{ name: 'petclinic', path: '.', buildSystem: 'MAVEN' }],
  layers: [
    { name: '(none)', count: 10 },
    { name: 'web', count: 5 },
  ],
  roles: [{ name: 'CONTROLLER', count: 5 }],
  endpoints: [{ httpMethod: 'GET', path: '/owners', handler: 'OwnerController.list()' }],
  endpointCount: 17,
  packages: [
    { id: 1, name: 'org.acme.owner', types: 11, afferent: 1, efferent: 1, instability: 0.5, abstractness: 0.1, distance: 0.4, inCycle: true },
  ],
  cycles: [{ size: 2, path: ['org.acme.owner', 'org.acme.vet', 'org.acme.owner'] }],
  hotspots: [],
  issuesBySeverity: [
    { severity: 'HIGH', count: 0 },
    { severity: 'MEDIUM', count: 1 },
    { severity: 'LOW', count: 0 },
    { severity: 'INFO', count: 0 },
  ],
  issues: [{ id: 'abc', severity: 'MEDIUM', type: 'PACKAGE_CYCLE', title: 'Packages owner and vet depend on each other', location: 'A.java:3' }],
  limitations: ['12 diagnostic(s) of category UNRESOLVED_CALL.', 'Analysis is static.'],
}

describe('overview', () => {
  it('summarises the report and offers the Markdown download', async () => {
    server.use(
      http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
      http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
      http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
      http.get('*/api/v1/snapshots/:id/report', () => HttpResponse.json(report)),
    )
    renderRoute(`/p/${PROJECT_ID}`) // the project root redirects to the overview

    const figures = await screen.findByRole('region', { name: 'Key figures' })
    expect(screen.getByRole('heading', { name: 'Overview', level: 2 })).toBeInTheDocument()
    expect(screen.getByText(`@ ${SHA.slice(0, 7)}`)).toBeInTheDocument()
    expect(within(figures).getByText('1,600')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Download report/ })).toHaveAttribute(
      'href',
      `/api/v1/snapshots/${SNAPSHOT_ID}/report/markdown`,
    )
    expect(screen.getByRole('link', { name: /Packages owner and vet depend on each other/ })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/issues?issue=abc`,
    )
    expect(screen.getByText(/1 cycle involving/)).toHaveTextContent('1 packages · 1 cycle involving 1 packages')
    expect(screen.getByText('No Spring role')).toBeInTheDocument()
    const limits = screen.getByRole('region', { name: /Limitations of this analysis/ })
    expect(within(limits).getByText('12 diagnostic(s) of category UNRESOLVED_CALL.')).toBeInTheDocument()
  })
})
