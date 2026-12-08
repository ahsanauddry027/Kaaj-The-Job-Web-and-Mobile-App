import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './api'

afterEach(() => {
  vi.unstubAllGlobals()
  document.cookie = 'XSRF-TOKEN=; Max-Age=0; Path=/'
})

describe('preparing a write request', () => {
  it('reports an offline token request as an API network error', async () => {
    const fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
    vi.stubGlobal('fetch', fetch)

    await expect(api.post('/auth/login', {})).rejects.toMatchObject({ status: 0 })
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it('preserves the token endpoint error and stops before sending the write', async () => {
    const fetch = vi.fn().mockResolvedValue(Response.json({ detail: 'Unavailable' }, { status: 503 }))
    vi.stubGlobal('fetch', fetch)

    await expect(api.post('/auth/login', {})).rejects.toMatchObject({ status: 503, message: 'Unavailable' })
    expect(fetch).toHaveBeenCalledTimes(1)
  })
})
