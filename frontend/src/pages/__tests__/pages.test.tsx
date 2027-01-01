import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../../auth'
import type { Project } from '../../types'
import { LoginPage } from '../LoginPage'
import { ProjectPage } from '../ProjectPage'

const project: Project = {
  id: 5, name: 'Demo shop', repository: 'asha/demo-shop', repositoryUrl: 'https://github.com/asha/demo-shop',
  defaultBranch: 'main', tokenHint: 'tp_...a1b2', createdAt: '2027-01-01T10:00:00Z',
  workflowStatus: null, workflowUrl: null, workflowUpdatedAt: null,
}

function mockApi(routes: Record<string, unknown>) {
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const path = String(input)
    const key = Object.keys(routes).find((k) => path === k || path.startsWith(k + '?'))
    if (key === undefined) return new Response('{"error":"Not signed in"}', { status: 401 })
    return new Response(JSON.stringify(routes[key]), { status: 200 })
  })
}

afterEach(() => vi.restoreAllMocks())

describe('LoginPage', () => {
  it('offers only "Sign in with GitHub": no username or password fields', async () => {
    mockApi({ '/api/auth/options': { githubLogin: true } })
    render(<MemoryRouter><AuthProvider><LoginPage /></AuthProvider></MemoryRouter>)
    const button = await screen.findByRole('link', { name: 'Sign in with GitHub' })
    expect(button).toHaveAttribute('href', '/oauth2/authorization/github')
    expect(screen.queryByLabelText(/password/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/username/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/create account/i)).not.toBeInTheDocument()
  })

  it('explains when the server has no GitHub OAuth App', async () => {
    mockApi({ '/api/auth/options': { githubLogin: false } })
    render(<MemoryRouter><AuthProvider><LoginPage /></AuthProvider></MemoryRouter>)
    expect(await screen.findByText(/not configured on this server/)).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Sign in with GitHub' })).not.toBeInTheDocument()
  })
})

function renderProject(url: string) {
  return render(
    <MemoryRouter initialEntries={[url]}>
      <Routes><Route path="/projects/:id" element={<ProjectPage />} /></Routes>
    </MemoryRouter>,
  )
}

describe('ProjectPage', () => {
  it('has no Source code or Test suite tabs', async () => {
    mockApi({ '/api/projects/5': project, '/api/projects/5/updates': [] })
    renderProject('/projects/5')
    await screen.findByRole('heading', { name: 'Demo shop' })
    for (const name of ['Update history', 'Test selections', 'Setup']) {
      expect(screen.getByRole('button', { name })).toBeInTheDocument()
    }
    expect(screen.queryByRole('button', { name: 'Source code' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Test suite' })).not.toBeInTheDocument()
  })

  it('Setup installs the workflow with one click, and explains a failed installation', async () => {
    mockApi({
      '/api/projects/5': project,
      '/api/projects/5/updates': [],
      '/api/projects/5/workflow': { path: '.github/workflows/testpilot.yml', content: 'name: TestPilot\n', problem: null,
        scopes: ['public_repo', 'workflow'] },
    })
    renderProject('/projects/5?tab=setup&workflow=error&reason=protected')
    expect(await screen.findByText(/default branch is protected/)).toBeInTheDocument()
    const install = await screen.findByRole('link', { name: 'Install workflow' })
    expect(install).toHaveAttribute('href', '/api/projects/5/workflow/install?mode=commit')
    screen.getByLabelText(/Open a pull request/).click()
    expect(await screen.findByRole('link', { name: 'Install workflow' })).toHaveAttribute(
      'href', '/api/projects/5/workflow/install?mode=pr')
    expect(screen.getByText('public_repo, workflow')).toBeInTheDocument()
  })
})
