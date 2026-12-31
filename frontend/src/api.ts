/**
 * Calls to the TestPilot backend. The session cookie identifies the user; changes (POST, DELETE)
 * also send the CSRF token that the backend puts in the XSRF-TOKEN cookie.
 */
export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

function csrfToken(): string | null {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/)
  return match ? decodeURIComponent(match[1]) : null
}

export async function api<T>(path: string, options: { method?: string; body?: unknown } = {}): Promise<T> {
  const method = options.method ?? 'GET'
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    let token = csrfToken()
    if (!token) {
      // The backend sets the cookie on any response; fetch one if we have none yet.
      await fetch('/api/auth/options', { credentials: 'same-origin' })
      token = csrfToken()
    }
    if (token) headers['X-XSRF-TOKEN'] = token
  }
  const response = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  })
  if (response.status === 204) return undefined as T
  const text = await response.text()
  const data = text ? JSON.parse(text) : undefined
  if (!response.ok) {
    throw new ApiError(response.status, data?.error ?? `Request failed (HTTP ${response.status})`)
  }
  return data as T
}
