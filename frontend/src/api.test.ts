import { afterEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError } from './api'

afterEach(() => {
  vi.restoreAllMocks()
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT'
})

describe('api', () => {
  it('sends the CSRF token from the cookie on changes', async () => {
    document.cookie = 'XSRF-TOKEN=abc%3D123'
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('{"ok":true}', { status: 200 }))
    await api('/api/projects', { method: 'POST', body: { name: 'x' } })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect((init.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('abc=123')
    expect(init.body).toBe('{"name":"x"}')
  })

  it('turns error responses into ApiError with the server message', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('{"error":"Project not found"}', { status: 404 }))
    await expect(api('/api/projects/9')).rejects.toEqual(new ApiError(404, 'Project not found'))
  })
})
