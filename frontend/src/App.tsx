import { useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchMe } from './api/dashboard'
import { logout } from './api/http'
import { RepositoryList } from './components/RepositoryList'
import { RepositoryView } from './components/RepositoryView'
import { RunView } from './components/RunView'
import { SignIn } from './components/SignIn'
import { ErrorBox, Loading } from './components/ui'
import { Link } from './components/Link'
import { navigate, useRoute } from './router'

function Page() {
  const route = useRoute()
  switch (route.name) {
    case 'home':
      return <RepositoryList />
    case 'repo':
      return <RepositoryView id={route.id} />
    case 'run':
      return <RunView id={route.id} />
    default:
      return <p className="text-slate-600">This page doesn’t exist.</p>
  }
}

export default function App() {
  const queryClient = useQueryClient()
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe })

  async function signOut() {
    await logout()
    queryClient.clear()
    navigate('/')
  }

  return (
    <div className="min-h-screen bg-slate-50">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-5xl items-center justify-between px-6 py-4">
          <Link to="/" className="text-xl font-bold text-slate-900">
            TestPilot
          </Link>
          {me.data ? (
            <div className="flex items-center gap-3 text-sm text-slate-700">
              {me.data.avatarUrl && <img src={me.data.avatarUrl} alt="" className="h-7 w-7 rounded-full" />}
              <span>{me.data.login}</span>
              <button
                type="button"
                onClick={signOut}
                className="rounded-lg border border-slate-300 px-3 py-1 hover:bg-slate-50"
              >
                Sign out
              </button>
            </div>
          ) : (
            <span className="text-sm text-slate-500">Intelligent regression test selection</span>
          )}
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-6 py-8">
        {me.isPending && <Loading />}
        {me.error && <ErrorBox error={me.error} />}
        {me.data === null && <SignIn />}
        {me.data && <Page />}
      </main>
    </div>
  )
}
