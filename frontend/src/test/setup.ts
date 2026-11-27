import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll } from 'vitest'
import { resetCsrf } from '@/api/http'
import { resetTokenCounter, server } from './server'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetCsrf()
  resetTokenCounter()
  localStorage.clear()
  document.documentElement.classList.add('dark')
})
afterAll(() => server.close())
