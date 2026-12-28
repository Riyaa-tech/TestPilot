import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SystemStatus } from './SystemStatus'

function renderWithQuery() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <SystemStatus />
    </QueryClientProvider>,
  )
}

afterEach(() => vi.unstubAllGlobals())

describe('SystemStatus', () => {
  it('shows backend, schema and ML service status', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            name: 'TestPilot',
            version: '0.1.0',
            schemaVersion: '1',
            mlService: { status: 'DOWN' },
            github: { appConfigured: true, webhookSecretConfigured: false, loginConfigured: true },
          }),
        ),
      ),
    )

    renderWithQuery()

    expect(await screen.findByText('Up · v0.1.0')).toBeInTheDocument()
    expect(screen.getByText('Version 1')).toBeInTheDocument()
    expect(screen.getByText('DOWN')).toBeInTheDocument()
    expect(screen.getByText('Missing')).toBeInTheDocument()
    expect(screen.getAllByText('Configured')).toHaveLength(2)
  })

  it('reports an unreachable backend', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 502 })))

    renderWithQuery()

    expect(await screen.findByText('Unreachable (Backend returned 502)')).toBeInTheDocument()
  })
})
