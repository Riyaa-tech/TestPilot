import { screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { BANK, fakeApi, renderWithQuery } from './test/fakeApi'

afterEach(() => {
  vi.unstubAllGlobals()
  window.history.pushState(null, '', '/')
})

describe('App', () => {
  it('asks people who are not signed in to sign in with GitHub', async () => {
    fakeApi({
      '/api/v1/me': 401,
      '/api/v1/auth/config': { loginEnabled: true, loginUrl: '/oauth2/authorization/github' },
      '/api/v1/system/info': { name: 'TestPilot', version: '0.1.0', schemaVersion: '5', mlService: { status: 'UP' } },
    })

    renderWithQuery(<App />)

    const button = await screen.findByRole('link', { name: 'Sign in with GitHub' })
    expect(button).toHaveAttribute('href', '/oauth2/authorization/github')
  })

  it('says so when sign-in is not set up', async () => {
    fakeApi({
      '/api/v1/me': 401,
      '/api/v1/auth/config': { loginEnabled: false, loginUrl: '/oauth2/authorization/github' },
    })

    renderWithQuery(<App />)

    expect(await screen.findByText(/Sign-in isn’t set up on this server yet/)).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Sign in with GitHub' })).not.toBeInTheDocument()
  })

  it('reports a failed sign-in', async () => {
    window.history.pushState(null, '', '/?login=failed')
    fakeApi({ '/api/v1/me': 401, '/api/v1/auth/config': { loginEnabled: true, loginUrl: '/x' } })

    renderWithQuery(<App />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Sign-in didn’t work')
  })

  it('lists the signed-in person’s repositories', async () => {
    fakeApi({
      '/api/v1/me': { login: 'asha', avatarUrl: null },
      '/api/v1/dashboard/repositories': [BANK],
    })

    renderWithQuery(<App />)

    expect(await screen.findByRole('link', { name: 'demo-org/bank' })).toHaveAttribute('href', '/repos/1')
    expect(screen.getByText('asha')).toBeInTheDocument()
    expect(screen.getByText('3 of 20')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument()
  })
})
