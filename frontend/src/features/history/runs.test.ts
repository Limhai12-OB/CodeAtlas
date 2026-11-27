import { describe, expect, it } from 'vitest'
import { groupLanguages } from './runs'

const lang = (language: string, files: number) => ({ language, files, bytes: files * 10 })

describe('groupLanguages', () => {
  it('folds the tail and the existing Other bucket into one Other row', () => {
    const rows = groupLanguages([lang('Java', 50), lang('Other', 6), lang('HTML', 12), lang('SQL', 7), lang('CSS', 5)], 2)
    expect(rows.map((r) => r.language)).toEqual(['Java', 'HTML', 'Other'])
    expect(rows[2]).toEqual({ language: 'Other', files: 18, bytes: 180 })
  })

  it('returns languages untouched when nothing needs grouping', () => {
    expect(groupLanguages([lang('Java', 3), lang('XML', 1)], 8).map((r) => r.language)).toEqual(['Java', 'XML'])
  })
})
