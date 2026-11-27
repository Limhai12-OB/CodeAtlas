import { defineConfig } from '@playwright/test'

/**
 * End-to-end smoke test against a running stack (docker compose up). Not part of `npm test`.
 *   CODEATLAS_E2E_URL=http://localhost:3000 npm run e2e
 * Uses the installed Google Chrome by default; set CODEATLAS_E2E_BROWSER=chromium after
 * `npx playwright install chromium` (e.g. in CI).
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 120_000,
  expect: { timeout: 15_000 },
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: process.env.CODEATLAS_E2E_URL ?? 'http://localhost:3000',
    ignoreHTTPSErrors: process.env.CODEATLAS_E2E_INSECURE_TLS === 'true',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    ...(process.env.CODEATLAS_E2E_BROWSER === 'chromium' ? {} : { channel: 'chrome' }),
  },
})
