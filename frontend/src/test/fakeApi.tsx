import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { vi } from 'vitest'

/** Stubs fetch: each URL path answers with its JSON body, or a bare status number. */
export function fakeApi(routes: Record<string, unknown>) {
  const calls: string[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string) => {
      calls.push(url)
      const answer = routes[url]
      if (answer === undefined) {
        return new Response('', { status: 404 })
      }
      if (typeof answer === 'number') {
        return new Response('', { status: answer })
      }
      return new Response(JSON.stringify(answer), { status: 200 })
    }),
  )
  return calls
}

export function renderWithQuery(ui: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}

export const BANK = {
  id: 1,
  fullName: 'demo-org/bank',
  role: 'VIEWER',
  stage: 'learning',
  fullRuns: 3,
  fullRunsNeeded: 20,
  lastRunAt: '2026-12-18T10:00:00Z',
}

export const RUN = {
  id: 42,
  createdAt: '2026-12-18T10:00:00Z',
  sha: 'c'.repeat(40),
  branch: 'main',
  runId: 1001,
  runAttempt: 1,
  eventName: 'push',
  decision: 'FULL',
  reason: 'learning',
  result: { runKind: 'FULL', tests: 5, failed: 1, skipped: 0, durationMs: 1000 },
  analysisStatus: 'DONE',
  shadow: [
    {
      selector: 'B2_static',
      fullSuite: false,
      picked: 1,
      evaluated: true,
      failingClasses: 1,
      caught: 1,
      classesRun: 2,
      classesSelected: 1,
      selectedMs: 840,
      totalMs: 1000,
    },
  ],
}
