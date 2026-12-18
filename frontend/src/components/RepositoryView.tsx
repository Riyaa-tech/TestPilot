import { useInfiniteQuery } from '@tanstack/react-query'
import { fetchRepository, type ShadowSummary } from '../api/dashboard'
import { formatDuration, formatShare, formatTime, selectorName, shadowText, shortSha } from '../format'
import { Link } from './Link'
import { RunOutcome } from './RunOutcome'
import { Card, ErrorBox, Loading, StageBadge, StatTile, Table } from './ui'

function SummaryTiles({ summary }: { summary: ShadowSummary }) {
  const caught = summary.failingClassesTotal
    ? `${summary.failingClassesCaught} of ${summary.failingClassesTotal}`
    : '–'
  return (
    <div>
      <h3 className="mb-2 font-medium text-slate-900">{selectorName(summary.selector)}</h3>
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        <StatTile label="Test time it would use" value={formatShare(summary.timeShare)} note="share of the full suite" />
        <StatTile
          label="Runs with a missed failure"
          value={`${summary.runsWithAMiss} of ${summary.runsWithFailures}`}
          note="runs where something failed"
        />
        <StatTile label="Failing test classes caught" value={caught} />
        <StatTile
          label="Runs scored"
          value={String(summary.evaluatedRuns)}
          note={`${summary.fullSuiteRuns} needed all tests`}
        />
      </div>
    </div>
  )
}

export function RepositoryView({ id }: { id: number }) {
  const query = useInfiniteQuery({
    queryKey: ['repository', id],
    queryFn: ({ pageParam }) => fetchRepository(id, pageParam),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (last) => last.nextBefore ?? undefined,
  })

  if (query.isPending) {
    return <Loading />
  }
  if (query.error) {
    return <ErrorBox error={query.error} />
  }
  const first = query.data.pages[0]
  const repo = first.repository
  const runs = query.data.pages.flatMap((page) => page.runs)

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center gap-3">
        <Link to="/">Repositories</Link>
        <span className="text-slate-400">/</span>
        <h1 className="text-xl font-semibold text-slate-900">{repo.fullName}</h1>
        <StageBadge stage={repo.stage} />
      </div>

      <Card title="Shadow mode">
        <p className="mb-4 text-sm text-slate-600">
          Every test still runs. For each full run, TestPilot checks which tests its selectors <em>would</em> have
          picked, and whether that would have caught the real failures.
          {repo.stage === 'learning' &&
            ` Learning: ${repo.fullRuns} of ${repo.fullRunsNeeded} full runs recorded.`}
        </p>
        {first.shadowSummary.length === 0 ? (
          <p className="text-slate-600">No scored runs yet. Scores appear after the first full run with results.</p>
        ) : (
          <div className="space-y-6">
            {first.shadowSummary.map((summary) => (
              <SummaryTiles key={summary.selector} summary={summary} />
            ))}
          </div>
        )}
      </Card>

      <Card title="Runs">
        {runs.length === 0 ? (
          <p className="text-slate-600">No workflow runs yet.</p>
        ) : (
          <Table headers={['When', 'Commit', 'Tests', 'Test time', selectorName('B2_static')]}>
            {runs.map((run) => (
              <tr key={run.id} className="border-b border-slate-100 last:border-0">
                <td className="py-2 pr-4">
                  <Link to={`/runs/${run.id}`}>{formatTime(run.createdAt)}</Link>
                </td>
                <td className="py-2 pr-4 font-mono text-xs">
                  {shortSha(run.sha)}
                  {run.branch && <span className="ml-2 font-sans text-slate-500">{run.branch}</span>}
                </td>
                <td className="py-2 pr-4">
                  <RunOutcome run={run} />
                </td>
                <td className="py-2 pr-4">{run.result ? formatDuration(run.result.durationMs) : '–'}</td>
                <td className="py-2 pr-4">{shadowText(run.shadow.find((s) => s.selector === 'B2_static'))}</td>
              </tr>
            ))}
          </Table>
        )}
        {query.hasNextPage && (
          <button
            type="button"
            onClick={() => query.fetchNextPage()}
            disabled={query.isFetchingNextPage}
            className="mt-4 rounded-lg border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50"
          >
            {query.isFetchingNextPage ? 'Loading…' : 'Show older runs'}
          </button>
        )}
      </Card>
    </div>
  )
}
