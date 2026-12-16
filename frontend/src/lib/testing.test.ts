import { describe, expect, it } from 'vitest'
import { cleanAuthValue, unauthorizedShare } from '@/lib/testing'

const JWT = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl'

describe('cleanAuthValue', () => {
  it('leaves a correct value alone', () => {
    expect(cleanAuthValue('Authorization', `Bearer ${JWT}`)).toEqual({ value: `Bearer ${JWT}`, fixes: [], warning: null })
  })

  it('trims spaces and line breaks around the value', () => {
    expect(cleanAuthValue('Authorization', `  Bearer ${JWT}\n`)).toMatchObject({
      value: `Bearer ${JWT}`,
      fixes: ['trimmed spaces'],
    })
  })

  it('removes a repeated scheme, whatever its case', () => {
    expect(cleanAuthValue('Authorization', `Bearer bearer Bearer ${JWT}`)).toMatchObject({
      value: `Bearer ${JWT}`,
      fixes: ['removed a repeated “Bearer”'],
      warning: null,
    })
  })

  it('drops a pasted header name', () => {
    expect(cleanAuthValue('authorization', `Authorization: Bearer ${JWT}`).value).toBe(`Bearer ${JWT}`)
  })

  it('adds Bearer to a bare JWT', () => {
    expect(cleanAuthValue('Authorization', JWT)).toMatchObject({
      value: `Bearer ${JWT}`,
      fixes: ['added “Bearer” before the token'],
    })
  })

  it('joins a token broken by spaces', () => {
    const [a, b] = [JWT.slice(0, 20), JWT.slice(20)]
    expect(cleanAuthValue('Authorization', `Bearer ${a} ${b}`).value).toBe(`Bearer ${JWT}`)
  })

  it('warns about an unknown scheme instead of guessing', () => {
    const cleaned = cleanAuthValue('Authorization', `Baerer ${JWT}`)
    expect(cleaned.value).toBe(`Baerer ${JWT}`)
    expect(cleaned.warning).toBe(
      '“Baerer” is not a known auth scheme. A token like this one is usually sent as “Bearer <token>”.',
    )
  })

  it('accepts other known schemes', () => {
    expect(cleanAuthValue('Authorization', 'Basic dXNlcjpwYXNz').warning).toBeNull()
  })

  it('only trims values of other headers', () => {
    expect(cleanAuthValue('X-API-Key', ` ${JWT} `)).toEqual({ value: JWT, fixes: ['trimmed spaces'], warning: null })
    expect(cleanAuthValue('Cookie', ' a=1; b=2 ').value).toBe('a=1; b=2')
  })

  it('keeps an empty value empty', () => {
    expect(cleanAuthValue('Authorization', '   ')).toEqual({ value: '', fixes: [], warning: null })
  })
})

describe('unauthorizedShare', () => {
  it('counts answered results and 401s, ignoring requests that were not answered', () => {
    expect(
      unauthorizedShare([{ statusCode: 401 }, { statusCode: 403 }, { statusCode: null }, { statusCode: 401 }]),
    ).toEqual({ answered: 3, unauthorized: 2 })
  })
})
