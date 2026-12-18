import { useQuery } from '@tanstack/react-query'
import { fetchAuthConfig } from '../api/dashboard'
import { SystemStatus } from './SystemStatus'
import { Card } from './ui'

export function SignIn() {
  const { data } = useQuery({ queryKey: ['auth-config'], queryFn: fetchAuthConfig })
  const failed = new URLSearchParams(window.location.search).get('login') === 'failed'

  return (
    <div className="space-y-6">
      <Card title="Sign in">
        <p className="mb-4 text-slate-600">
          Sign in with your GitHub account. You’ll see the repositories you can see on GitHub that have
          TestPilot installed, and nothing else.
        </p>
        {failed && (
          <p role="alert" className="mb-4 rounded-lg border border-rose-200 bg-rose-50 p-3 text-slate-800">
            Sign-in didn’t work. Please try again. If it keeps failing, GitHub may be unreachable.
          </p>
        )}
        {data?.loginEnabled ? (
          <a
            href={data.loginUrl}
            className="inline-block rounded-lg bg-slate-900 px-4 py-2 font-medium text-white hover:bg-slate-700"
          >
            Sign in with GitHub
          </a>
        ) : (
          data && (
            <p className="text-slate-600">
              Sign-in isn’t set up on this server yet (the GitHub App’s client secret is missing).
            </p>
          )
        )}
      </Card>
      <SystemStatus />
    </div>
  )
}
