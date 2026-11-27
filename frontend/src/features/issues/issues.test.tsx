import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import type { Issue, IssueList } from '@/api/insights'
import { project, PROJECT_ID, snapshot, SNAPSHOT_ID } from '@/test/fixtures'
import { renderRoute } from '@/test/render'
import { server, testUser } from '@/test/server'

// CodeMirror needs layout APIs jsdom lacks; what matters here is which source is requested and highlighted.
vi.mock('@/components/CodeView', () => ({
  CodeView: ({ text, highlighted }: { text: string; highlighted: number[] }) => (
    <pre data-testid="code-view" data-highlighted={highlighted.join(',')}>
      {text}
    </pre>
  ),
}))

const node = (id: number, name: string) => ({ id, key: `type:com.acme.${name}`, kind: 'CLASS', name })

const cycle: Issue = {
  id: 'a1b2c3d4e5f60718',
  type: 'PACKAGE_CYCLE',
  severity: 'HIGH',
  title: 'Cycle between 5 packages',
  description: '5 packages depend on each other. Example: web → service → web.',
  whyItMatters: 'Code in a cycle cannot be released separately.',
  nodes: [node(1, 'web'), node(2, 'service')],
  primaryNode: node(1, 'web'),
  evidence: [
    { path: 'src/main/java/com/acme/web/A.java', line: 12, label: 'A calls B', nodeId: 10 },
    { path: 'src/main/java/com/acme/service/B.java', line: 30, label: 'B references A', nodeId: 11 },
  ],
  metrics: { packages: '5', 'example cycle': 'web → service → web' },
  investigationSteps: ['Review each step.', 'Remove the lightest dependency.'],
}

const injection: Issue = {
  ...cycle,
  id: '0000000000000001',
  type: 'FIELD_INJECTION',
  severity: 'LOW',
  title: 'OrderService uses field injection (1 field)',
  nodes: [node(5, 'OrderService')],
  primaryNode: node(5, 'OrderService'),
  evidence: [{ path: 'src/main/java/com/acme/OrderService.java', line: 12, label: 'Field injection of OrderRepository', nodeId: 5 }],
  metrics: {},
}

const list: IssueList = {
  items: [cycle, injection],
  bySeverity: [
    { severity: 'HIGH', count: 1 },
    { severity: 'MEDIUM', count: 0 },
    { severity: 'LOW', count: 1 },
    { severity: 'INFO', count: 0 },
  ],
  byType: [
    { type: 'PACKAGE_CYCLE', count: 1 },
    { type: 'FIELD_INJECTION', count: 1 },
    { type: 'GOD_CLASS', count: 0 },
  ],
  rules: [{ type: 'PACKAGE_CYCLE', name: 'Package cycle', rule: 'Packages that depend on each other.' }],
  notes: ['Package cycles were not checked for module x.'],
  elapsedMs: 12,
}

function backend(items: IssueList = list) {
  const content: URLSearchParams[] = []
  server.use(
    http.get('*/api/v1/auth/me', () => HttpResponse.json(testUser)),
    http.get('*/api/v1/projects/:id', () => HttpResponse.json(project())),
    http.get('*/api/v1/projects/:id/analyses', () => HttpResponse.json([snapshot()])),
    http.get('*/api/v1/snapshots/:id/issues', () => HttpResponse.json(items)),
    http.get('*/api/v1/snapshots/:id/files/content', ({ request }) => {
      const q = new URL(request.url).searchParams
      content.push(q)
      return HttpResponse.json({
        path: q.get('path'),
        language: 'Java',
        totalLines: 80,
        startLine: Number(q.get('from')),
        endLine: Number(q.get('to')),
        text: `// ${q.get('path')}`,
        truncated: false,
      })
    }),
  )
  return content
}

describe('architecture issues', () => {
  it('lists issues most severe first and filters by severity and type', async () => {
    backend()
    const { router } = renderRoute(`/p/${PROJECT_ID}/issues`)
    const user = userEvent.setup()
    const nav = await screen.findByRole('navigation', { name: 'Issues' })
    const items = within(nav).getAllByRole('button', { name: /Cycle between|field injection/ })
    expect(items.map((b) => b.textContent)).toEqual([
      'HighCycle between 5 packagesPackage cycle',
      'LowOrderService uses field injection (1 field)Field injection',
    ])

    await user.click(within(nav).getByRole('button', { name: 'Low 1' }))
    expect(router.state.location.search).toContain('severity=LOW')
    expect(within(nav).queryByText('Cycle between 5 packages')).not.toBeInTheDocument()

    await user.click(within(nav).getByRole('button', { name: 'Low 1' }))
    await user.selectOptions(within(nav).getByRole('combobox', { name: 'Issue type' }), 'PACKAGE_CYCLE')
    expect(within(nav).queryByText('OrderService uses field injection (1 field)')).not.toBeInTheDocument()
    expect(within(nav).getByRole('option', { name: 'Package cycle (1)' })).toBeInTheDocument()
    expect(within(nav).queryByRole('option', { name: /Large class/ })).not.toBeInTheDocument() // types without issues
  })

  it('shows why an issue matters, its evidence in the source and how to investigate', async () => {
    const content = backend()
    renderRoute(`/p/${PROJECT_ID}/issues?issue=${cycle.id}`)
    const user = userEvent.setup()
    const detail = await screen.findByRole('article', { name: 'Cycle between 5 packages' })
    expect(within(detail).getByText('Code in a cycle cannot be released separately.')).toBeInTheDocument()
    expect(within(detail).getByText('web → service → web')).toBeInTheDocument()
    expect(within(detail).getByRole('link', { name: /Open web in explorer/ })).toHaveAttribute(
      'href',
      `/p/${PROJECT_ID}/explorer?snapshot=${SNAPSHOT_ID}&node=1`,
    )
    expect(within(detail).getAllByRole('listitem').map((li) => li.textContent)).toEqual(
      expect.arrayContaining(['Review each step.', 'Remove the lightest dependency.']),
    )

    // The first evidence opens right away, centred on its line.
    let code = await within(detail).findByTestId('code-view')
    expect(code).toHaveAttribute('data-highlighted', '12')
    expect(content.at(-1)!.get('path')).toBe('src/main/java/com/acme/web/A.java')
    expect(content.at(-1)!.get('from')).toBe('4')

    await user.click(within(detail).getByRole('button', { name: /B references A/ }))
    await waitFor(() => expect(content.at(-1)!.get('path')).toBe('src/main/java/com/acme/service/B.java'))
    code = await within(detail).findByTestId('code-view')
    await waitFor(() => expect(code).toHaveAttribute('data-highlighted', '30'))
  })

  it('explains the rules and notes, and says when nothing was found', async () => {
    backend({ ...list, items: [], bySeverity: list.bySeverity.map((s) => ({ ...s, count: 0 })), byType: [] })
    renderRoute(`/p/${PROJECT_ID}/issues`)
    expect(await screen.findByText('No issues found by the rules below.')).toBeInTheDocument()
    expect(screen.getByText('Packages that depend on each other.')).toBeInTheDocument()
    expect(screen.getByText('Package cycles were not checked for module x.')).toBeInTheDocument()
  })
})
