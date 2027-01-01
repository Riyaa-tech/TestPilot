import { useEffect, useState } from 'react'
import { Navigate, useSearchParams } from 'react-router'
import { api } from '../api'
import { useAuth } from '../auth'
import { Logo } from '../components/Logo'

const GITHUB_MARK = (
  <svg width="20" height="20" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
    <path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27s1.36.09 2 .27c1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.01 8.01 0 0 0 16 8c0-4.42-3.58-8-8-8" />
  </svg>
)

/** The only way in: "Sign in with GitHub". TestPilot has no passwords of its own. */
export function LoginPage() {
  const { user } = useAuth()
  const [params] = useSearchParams()
  const [githubLogin, setGithubLogin] = useState<boolean | null>(null)

  useEffect(() => {
    api<{ githubLogin: boolean }>('/api/auth/options').then((o) => setGithubLogin(o.githubLogin), () => setGithubLogin(false))
  }, [])

  if (user) return <Navigate to="/projects" replace />

  return (
    <div className="container py-5" style={{ maxWidth: 440 }}>
      <div className="text-center mb-4">
        <Logo size={64} />
        <h1 className="h3 fw-semibold mt-3 mb-1">TestPilot</h1>
        <p className="text-secondary mb-0">Runs only the tests a code change can affect.</p>
      </div>
      <div className="card shadow-sm">
        <div className="card-body p-4">
          <h2 className="h5 mb-3">Sign in</h2>
          {params.get('error') === 'github' && (
            <div className="alert alert-danger" role="alert">GitHub sign-in did not complete. Please try again.</div>
          )}
          {githubLogin === false ? (
            <div className="alert alert-warning mb-0" role="alert">
              GitHub sign-in is not configured on this server. The administrator needs to set <code>GITHUB_CLIENT_ID</code>{' '}
              and <code>GITHUB_CLIENT_SECRET</code> (a GitHub OAuth App).
            </div>
          ) : (
            <a
              className={`btn btn-dark w-100 d-flex align-items-center justify-content-center gap-2 py-2 ${githubLogin ? '' : 'disabled'}`}
              href="/oauth2/authorization/github"
              aria-disabled={!githubLogin}
            >
              {GITHUB_MARK}
              Sign in with GitHub
            </a>
          )}
          <p className="small text-secondary mt-3 mb-0">
            You sign in on GitHub's own page; TestPilot never sees your GitHub password. It asks only to read your
            profile and public repositories. Installing the workflow in a repository asks for permission separately, when
            you use it.
          </p>
        </div>
      </div>
    </div>
  )
}
