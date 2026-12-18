/** An HTTP error from the backend, keeping the status (401 = not signed in, 404 = not found). */
export class ApiError extends Error {
  readonly status: number

  constructor(status: number) {
    super(`Backend returned ${status}`)
    this.status = status
  }
}

export async function getJson<T>(path: string): Promise<T> {
  const response = await fetch(path, {
    credentials: 'same-origin',
    headers: { Accept: 'application/json' },
  })
  if (!response.ok) {
    throw new ApiError(response.status)
  }
  return response.json() as Promise<T>
}

function readCookie(name: string): string | undefined {
  return document.cookie
    .split('; ')
    .find((part) => part.startsWith(`${name}=`))
    ?.slice(name.length + 1)
}

/**
 * Ends the session. The CSRF token comes from the XSRF-TOKEN cookie, which only pages on this
 * site can read, so another site can't log people out (or do anything else) on their behalf.
 */
export async function logout(): Promise<void> {
  const token = readCookie('XSRF-TOKEN')
  const response = await fetch('/api/v1/auth/logout', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'X-XSRF-TOKEN': token ? decodeURIComponent(token) : '' },
  })
  if (!response.ok) {
    throw new ApiError(response.status)
  }
}
