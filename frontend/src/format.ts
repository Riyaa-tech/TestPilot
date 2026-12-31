export function shortSha(sha: string | null | undefined): string {
  return sha ? sha.slice(0, 7) : ''
}

/** "31 Dec 2026, 14:05" in the user's time zone. */
export function dateTime(iso: string | null | undefined): string {
  if (!iso) return '–'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString(undefined, { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' })
}

export function percent(value: number): string {
  return `${Math.round(value * 100)}%`
}

/** "com.shop.OrderServiceTest" -> "OrderServiceTest" */
export function simpleName(className: string): string {
  return className.slice(className.lastIndexOf('.') + 1)
}

export function githubLinks(repositoryUrl: string) {
  return {
    commit: (sha: string) => `${repositoryUrl}/commit/${sha}`,
    tree: (sha: string) => `${repositoryUrl}/tree/${sha}`,
    blob: (sha: string, path: string) => `${repositoryUrl}/blob/${sha}/${path}`,
    blame: (sha: string, path: string) => `${repositoryUrl}/blame/${sha}/${path}`,
  }
}
