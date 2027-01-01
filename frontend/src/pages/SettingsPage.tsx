import { useAuth } from '../auth'

export function SettingsPage() {
  const { user } = useAuth()
  if (!user) return null
  return (
    <>
      <h1 className="h4 mb-3">Settings</h1>
      <div className="card" style={{ maxWidth: 640 }}>
        <div className="card-body">
          <h2 className="h6">Account</h2>
          <dl className="row mb-0">
            <dt className="col-sm-4 fw-normal text-secondary">GitHub account</dt>
            <dd className="col-sm-8">
              {user.githubLogin ? (
                <a href={`https://github.com/${user.githubLogin}`} target="_blank" rel="noreferrer">{user.githubLogin}</a>
              ) : '–'}
            </dd>
            <dt className="col-sm-4 fw-normal text-secondary">TestPilot username</dt>
            <dd className="col-sm-8">{user.username}</dd>
            <dt className="col-sm-4 fw-normal text-secondary">Email</dt>
            <dd className="col-sm-8 mb-0">{user.email}</dd>
          </dl>
          <p className="small text-secondary mt-3 mb-0">
            You sign in with GitHub. TestPilot keeps GitHub access only for your current session and never stores it. To
            remove TestPilot's access, revoke it in GitHub under Settings → Applications.
          </p>
        </div>
      </div>
    </>
  )
}
