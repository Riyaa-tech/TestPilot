import { describe, expect, it } from 'vitest'
import { parseRoute } from './router'

describe('parseRoute', () => {
  it('knows the three pages', () => {
    expect(parseRoute('/')).toEqual({ name: 'home' })
    expect(parseRoute('/repos/12')).toEqual({ name: 'repo', id: 12 })
    expect(parseRoute('/runs/345/')).toEqual({ name: 'run', id: 345 })
  })

  it('treats anything else as not found', () => {
    expect(parseRoute('/repos/abc')).toEqual({ name: 'notFound' })
    expect(parseRoute('/runs/1/../../admin')).toEqual({ name: 'notFound' })
    expect(parseRoute('/settings')).toEqual({ name: 'notFound' })
  })
})
