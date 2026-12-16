import { randomBytes } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { zipDirectory } from './zip.ts'

/*
 * Smoke test of the real stack (M9): sign up, import a Spring project as a ZIP, wait for the analysis and walk
 * every page. Uses the engine's `spring` fixture so expectations are known (docs/02, SpringDetectorTest).
 */
const FIXTURE = new URL('../../backend/codeatlas-analysis-engine/src/test/resources/fixtures/spring', import.meta.url).pathname

test('sign up, import, analyse and explore a project', async ({ page }) => {
  const id = randomBytes(4).toString('hex')
  await page.goto('/register')
  await page.getByLabel('Name').fill('Smoke Test')
  await page.getByLabel('Email').fill(`smoke-${id}@example.test`)
  await page.getByLabel('Password').fill(randomBytes(12).toString('base64url')) // throwaway test account
  await page.getByRole('button', { name: 'Create account' }).click()

  // Import the fixture as a ZIP.
  await page.getByRole('button', { name: 'Import repository' }).click()
  await page.getByRole('tab', { name: 'ZIP archive' }).click()
  await page.locator('input[type=file]').setInputFiles({
    name: 'clinic.zip',
    mimeType: 'application/zip',
    buffer: zipDirectory(FIXTURE, 'clinic'),
  })
  await page.getByLabel('Project name').fill(`clinic-${id}`)
  await page.getByRole('button', { name: 'Upload and analyse' }).click()

  // Analysis history: live progress ends in a completed run.
  await expect(page).toHaveURL(/\/history/)
  await expect(page.getByText('Completed').first()).toBeVisible({ timeout: 60_000 })

  // Overview: the deterministic report.
  await page.getByRole('link', { name: 'Overview' }).click()
  await expect(page.getByRole('region', { name: 'Key figures' })).toContainText('HTTP endpoints')
  await expect(page.getByRole('link', { name: /Download report/ })).toBeVisible()

  // Architecture Explorer: modules open on first visit and packages appear on the canvas.
  await page.getByRole('link', { name: 'Architecture Explorer' }).click()
  await expect(page.getByRole('button', { name: 'Expand com.acme.clinic.web' })).toBeVisible()

  // API Explorer: endpoints from the fixture's controllers, with a request flow.
  await page.getByRole('link', { name: 'API Explorer' }).click()
  await page.getByRole('button', { name: /GET\s*\/api\/owners\/\{id\}/ }).click()
  await expect(page.getByRole('group', { name: /Request flow/ })).toBeVisible()
  await expect(page.getByRole('link', { name: /OwnerServiceImpl, service: open in explorer/ })).toBeVisible()
  await expect(page.getByRole('table', { name: 'Request parameters' })).toBeVisible()

  // Endpoint Tests: a start form when the server allows targets, otherwise how to enable them.
  await page.getByRole('link', { name: 'Endpoint Tests' }).click()
  await expect(
    page.getByRole('form', { name: 'Start endpoint test' }).or(page.getByText('Endpoint tests are off on this server')),
  ).toBeVisible()

  // Dependencies: the service ↔ config package cycle.
  await page.getByRole('link', { name: 'Dependencies' }).click()
  await expect(page.getByText(/1 cycle/)).toBeVisible()

  // Architecture Issues: evidence opens the source.
  await page.getByRole('link', { name: 'Architecture Issues' }).click()
  await page.getByRole('navigation', { name: 'Issues' }).getByRole('listitem').first().getByRole('button').click()
  await expect(page.getByRole('figure', { name: /Source / })).toBeVisible()

  // AI Assistant: code search works whether or not AI is configured.
  await page.getByRole('link', { name: 'AI Assistant' }).click()
  // With AI on there are Ask / Search tabs; with AI off the page explains that and shows search directly.
  const searchTab = page.getByRole('tab', { name: 'Search code' })
  await expect(searchTab.or(page.getByRole('note').filter({ hasText: 'AI is switched off' }))).toBeVisible()
  if (await searchTab.isVisible()) await searchTab.click()
  await page.getByRole('textbox', { name: 'Search code' }).fill('OwnerController')
  await page.getByRole('button', { name: 'Search', exact: true }).click()
  await expect(page.getByRole('list', { name: 'Results' })).toContainText('OwnerController')
})
