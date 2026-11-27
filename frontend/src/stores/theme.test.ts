import { describe, expect, it } from 'vitest'
import { applyTheme, useThemeStore } from './theme'

describe('theme store', () => {
  it('defaults to dark and toggles to light', () => {
    useThemeStore.setState({ theme: 'dark' })
    useThemeStore.getState().toggle()
    expect(useThemeStore.getState().theme).toBe('light')
  })

  it('persists under the key read by theme-init.js before first paint', () => {
    useThemeStore.getState().setTheme('light')
    expect(JSON.parse(localStorage.getItem('codeatlas.theme')!).state.theme).toBe('light')
  })

  it('applies the theme as a class on <html>', () => {
    applyTheme('light')
    expect(document.documentElement).not.toHaveClass('dark')
    applyTheme('dark')
    expect(document.documentElement).toHaveClass('dark')
  })
})
