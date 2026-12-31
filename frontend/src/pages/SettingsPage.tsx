import { useSearchParams } from 'react-router'
import { useAuth } from '../auth'

const MESSAGES: Record<string, string> = {
  'github-linked-elsewhere': 'That GitHub account is already connected to another TestPilot account.',
  'github-not-configured': 'GitHub sign-in is not configured on this server.',
}

export function SettingsPage() {
  const { user } = useAuth()
  const [params] = useSearchParams()
  if (!user) return null
  const error = params.get('error')
  return (
    <>
      <h1 className="h4 mb-3">Settings</h1>
      {params.get('github') === 'connected' && <div className="alert alert-success">GitHub connected.</div>}
      {error && <div className="alert alert-danger">{MESSAGES[error] ?? 'Something went wrong.'}</div>}
      <div className="row g-4">
        <div className="col-lg-6">
          <div className="card">
            <div className="card-body">
              <h2 className="h6">Account</h2>
              <dl className="row mb-0">
                <dt className="col-sm-4 fw-normal text-secondary">Username</dt>
                <dd className="col-sm-8">{user.username}</dd>
                <dt className="col-sm-4 fw-normal text-secondary">Email</dt>
                <dd className="col-sm-8">{user.email}</dd>
                <dt className="col-sm-4 fw-normal text-secondary">Password</dt>
                <dd className="col-sm-8 mb-0">{user.hasPassword ? 'Set' : 'Not set (signed up with GitHub)'}</dd>
              </dl>
            </div>
          </div>
        </div>
        <div className="col-lg-6">
          <div className="card">
            <div className="card-body">
              <h2 className="h6">GitHub</h2>
              {user.githubLogin ? (
                <p>Connected as <strong>{user.githubLogin}</strong>.</p>
              ) : (
                <p>Not connected.</p>
              )}
              <p className="small text-secondary">
                Public repositories work without GitHub. To view the code of a private repository, connect GitHub in this
                session. You sign in on GitHub's own page; TestPilot keeps the GitHub access only for this session and does
                not store it.
              </p>
              <a className="btn btn-outline-dark" href="/api/auth/github/connect">
                {user.githubTokenInSession ? 'Reconnect GitHub' : 'Connect GitHub'}
              </a>
            </div>
          </div>
        </div>
      </div>
    </>
  )
}
