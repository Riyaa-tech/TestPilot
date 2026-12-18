import { useSyncExternalStore } from 'react'

/**
 * A tiny router for the three dashboard pages (no extra library needed):
 *   /            → my repositories
 *   /repos/12    → one repository
 *   /runs/345    → one workflow run
 */
export type Route =
  | { name: 'home' }
  | { name: 'repo'; id: number }
  | { name: 'run'; id: number }
  | { name: 'notFound' }

export function parseRoute(path: string): Route {
  if (path === '/' || path === '') {
    return { name: 'home' }
  }
  const match = /^\/(repos|runs)\/(\d{1,15})\/?$/.exec(path)
  if (match) {
    return { name: match[1] === 'repos' ? 'repo' : 'run', id: Number(match[2]) }
  }
  return { name: 'notFound' }
}

function subscribe(onChange: () => void) {
  window.addEventListener('popstate', onChange)
  return () => window.removeEventListener('popstate', onChange)
}

export function useRoute(): Route {
  const path = useSyncExternalStore(subscribe, () => window.location.pathname)
  return parseRoute(path)
}

export function navigate(to: string) {
  window.history.pushState(null, '', to)
  window.dispatchEvent(new PopStateEvent('popstate'))
  window.scrollTo?.(0, 0)
}
