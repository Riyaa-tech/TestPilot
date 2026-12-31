import { useEffect, useState, type FormEvent } from 'react'
import { Navigate, useSearchParams } from 'react-router'
import { api } from '../api'
import { useAuth } from '../auth'
import { ErrorAlert } from '../components/Alert'

/**
 * Sign in with a TestPilot account (username or email + password), create an account (username,
 * email, password), or continue with GitHub. TestPilot never asks for a GitHub password: GitHub
 * sign-in goes through GitHub's own page.
 */
export function LoginPage() {
  const { user, refresh } = useAuth()
  const [params] = useSearchParams()
  const [tab, setTab] = useState<'signin' | 'register'>('signin')
  const [githubLogin, setGithubLogin] = useState(false)
  const [error, setError] = useState<unknown>(params.get('error') === 'github' ? new Error('GitHub sign-in failed. Please try again.') : null)
  const [busy, setBusy] = useState(false)
  const [form, setForm] = useState({ username: '', email: '', password: '' })

  useEffect(() => {
    api<{ githubLogin: boolean }>('/api/auth/options').then((o) => setGithubLogin(o.githubLogin), () => setGithubLogin(false))
  }, [])

  if (user) return <Navigate to="/projects" replace />

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      if (tab === 'signin') {
        await api('/api/auth/login', { method: 'POST', body: { username: form.username, password: form.password } })
      } else {
        await api('/api/auth/register', { method: 'POST', body: form })
      }
      await refresh()
    } catch (err) {
      setError(err)
    } finally {
      setBusy(false)
    }
  }

  const field = (name: keyof typeof form) => ({
    value: form[name],
    onChange: (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [name]: e.target.value }),
  })

  return (
    <div className="container py-5" style={{ maxWidth: 460 }}>
      <div className="text-center mb-4">
        <h1 className="h3 fw-semibold mb-1">TestPilot</h1>
        <p className="text-secondary mb-0">Runs only the tests a code change can affect.</p>
      </div>
      <div className="card shadow-sm">
        <div className="card-header bg-white">
          <ul className="nav nav-tabs card-header-tabs">
            <li className="nav-item">
              <button type="button" className={`nav-link ${tab === 'signin' ? 'active' : ''}`} onClick={() => setTab('signin')}>
                Sign in
              </button>
            </li>
            <li className="nav-item">
              <button type="button" className={`nav-link ${tab === 'register' ? 'active' : ''}`} onClick={() => setTab('register')}>
                Create account
              </button>
            </li>
          </ul>
        </div>
        <div className="card-body p-4">
          <ErrorAlert error={error} />
          <form onSubmit={submit} noValidate={false}>
            <div className="mb-3">
              <label htmlFor="username" className="form-label">
                {tab === 'signin' ? 'Username or email' : 'Username'}
              </label>
              <input id="username" className="form-control" autoComplete="username" required minLength={3} {...field('username')} />
            </div>
            {tab === 'register' && (
              <div className="mb-3">
                <label htmlFor="email" className="form-label">
                  Email
                </label>
                <input id="email" type="email" className="form-control" autoComplete="email" required {...field('email')} />
              </div>
            )}
            <div className="mb-3">
              <label htmlFor="password" className="form-label">
                Password
              </label>
              <input
                id="password"
                type="password"
                className="form-control"
                autoComplete={tab === 'signin' ? 'current-password' : 'new-password'}
                required
                minLength={tab === 'register' ? 8 : 1}
                {...field('password')}
              />
              {tab === 'register' && <div className="form-text">At least 8 characters.</div>}
            </div>
            <button type="submit" className="btn btn-primary w-100" disabled={busy}>
              {busy ? 'Please wait…' : tab === 'signin' ? 'Sign in' : 'Create account'}
            </button>
          </form>
          <div className="d-flex align-items-center my-3 text-secondary small">
            <hr className="flex-grow-1" />
            <span className="px-2">or</span>
            <hr className="flex-grow-1" />
          </div>
          {githubLogin ? (
            <a className="btn btn-outline-dark w-100" href="/oauth2/authorization/github">
              Continue with GitHub
            </a>
          ) : (
            <p className="small text-secondary mb-0 text-center">
              GitHub sign-in is not configured on this server. Ask the administrator to set up a GitHub OAuth App.
            </p>
          )}
          <p className="small text-secondary mt-3 mb-0">
            GitHub credentials are entered only on GitHub's own page. TestPilot never sees your GitHub password.
          </p>
        </div>
      </div>
    </div>
  )
}
