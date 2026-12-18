import { useQuery } from '@tanstack/react-query'
import { fetchRepositories } from '../api/dashboard'
import { formatTime } from '../format'
import { Link } from './Link'
import { Card, ErrorBox, Loading, StageBadge, Table } from './ui'

export function RepositoryList() {
  const { data, isPending, error } = useQuery({ queryKey: ['repositories'], queryFn: fetchRepositories })

  return (
    <Card title="Your repositories">
      {isPending && <Loading />}
      {error && <ErrorBox error={error} />}
      {data && data.length === 0 && (
        <p className="text-slate-600">
          No repositories yet. Install the TestPilot GitHub App on a repository, then sign in again.
        </p>
      )}
      {data && data.length > 0 && (
        <Table headers={['Repository', 'Stage', 'Full runs recorded', 'Last run']}>
          {data.map((repo) => (
            <tr key={repo.id} className="border-b border-slate-100 last:border-0">
              <td className="py-2 pr-4">
                <Link to={`/repos/${repo.id}`}>{repo.fullName}</Link>
              </td>
              <td className="py-2 pr-4">
                <StageBadge stage={repo.stage} />
              </td>
              <td className="py-2 pr-4">
                {repo.stage === 'learning' ? `${repo.fullRuns} of ${repo.fullRunsNeeded}` : repo.fullRuns}
              </td>
              <td className="py-2 pr-4">{formatTime(repo.lastRunAt)}</td>
            </tr>
          ))}
        </Table>
      )}
    </Card>
  )
}
