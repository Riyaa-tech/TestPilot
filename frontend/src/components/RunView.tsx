import { useQuery } from '@tanstack/react-query'
import { fetchRun, type Analysis, type ShadowDetail } from '../api/dashboard'
import { formatDuration, formatRisk, formatTime, selectorName, shadowText, shortSha } from '../format'
import { Link } from './Link'
import { RunOutcome } from './RunOutcome'
import { Card, ErrorBox, Loading, Status, Table } from './ui'

const ANALYSIS_TEXT = {
  DONE: 'Analysed',
  NO_BASE: 'First commit: nothing to compare with',
  FAILED: 'Analysis failed, so all tests would run',
} as const

/** Policy P's own explanation: its decision, and each test class's estimated risk and reasons. */
function ModelCard({ shadow }: { shadow: ShadowDetail }) {
  const model = shadow.model
  if (!model) {
    return null
  }
  return (
    <Card title="Policy P: estimated failure risk (shadow mode)">
      <div className="space-y-3 text-sm text-slate-800">
        <p>
          A research prototype. Its answer is recorded and checked against the full run, but it
          never chooses which tests run: TestPilot always runs the full suite. Our evaluation did
          not show it to be safe on projects it was not trained on.
        </p>
        <p>
          <span className="text-slate-600">Would have decided: </span>
          {shadow.score.fullSuite ? 'run all tests' : model.decision === 'EXPANDED' ? 'expanded selection' : 'selection'}
          {model.reason && <> ({model.reason})</>}
          {model.modelVersion && <span className="text-slate-500"> · model {model.modelVersion}</span>}
        </p>
        {model.tests.length > 0 && (
          <Table headers={['Risk', 'Test class', 'Would run', 'Why']}>
            {model.tests.map((t) => (
              <tr key={t.test} className="border-b border-slate-100 last:border-0 align-top">
                <td className="py-2 pr-4 tabular-nums">{formatRisk(t.probability)}</td>
                <td className="py-2 pr-4 font-mono text-xs">{t.test}</td>
                <td className="py-2 pr-4">{shadow.score.fullSuite || t.selected ? 'Yes' : 'No'}</td>
                <td className="py-2 pr-4">{t.reasons.join('; ')}</td>
              </tr>
            ))}
          </Table>
        )}
        {model.testsScored > model.tests.length && (
          <p className="text-slate-600">Showing the {model.tests.length} riskiest of {model.testsScored} test classes.</p>
        )}
      </div>
    </Card>
  )
}

function AnalysisCard({ analysis }: { analysis: Analysis | null }) {
  return (
    <Card title="What changed">
      {!analysis ? (
        <p className="text-slate-600">The change analysis hasn’t finished yet.</p>
      ) : (
        <div className="space-y-3 text-sm text-slate-800">
          <p>
            {ANALYSIS_TEXT[analysis.status]}
            {analysis.baseSha && (
              <>
                {' '}against <span className="font-mono">{shortSha(analysis.baseSha)}</span>:{' '}
                {analysis.filesChanged} files changed, {analysis.testClassesFound} test classes found.
              </>
            )}
          </p>
          {analysis.fullSuiteReasons.length > 0 && (
            <div>
              <div className="font-medium">Only the full suite is safe, because:</div>
              <ul className="ml-5 list-disc">
                {analysis.fullSuiteReasons.map((reason) => (
                  <li key={reason}>{reason}</li>
                ))}
              </ul>
            </div>
          )}
          {analysis.categories.length > 0 && (
            <div className="flex flex-wrap gap-2">
              {analysis.categories.map((c) => (
                <span key={c} className="rounded border border-slate-200 px-2 py-0.5 text-xs text-slate-700">
                  {c.toLowerCase().replaceAll('_', ' ')}
                </span>
              ))}
            </div>
          )}
          <div>
            <div className="font-medium">Test classes that reach the changed code ({analysis.impactedTests.length})</div>
            {analysis.impactedTests.length === 0 ? (
              <p className="text-slate-600">None.</p>
            ) : (
              <ul className="ml-5 list-disc font-mono text-xs">
                {analysis.impactedTests.map((t) => (
                  <li key={t}>{t}</li>
                ))}
              </ul>
            )}
          </div>
          {analysis.error && <p className="text-slate-600">Reason: {analysis.error}</p>}
        </div>
      )}
    </Card>
  )
}

export function RunView({ id }: { id: number }) {
  const { data, isPending, error } = useQuery({ queryKey: ['run', id], queryFn: () => fetchRun(id) })

  if (isPending) {
    return <Loading />
  }
  if (error) {
    return <ErrorBox error={error} />
  }
  const { run, repository } = data

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center gap-3">
        <Link to="/">Repositories</Link>
        <span className="text-slate-400">/</span>
        <Link to={`/repos/${repository.id}`}>{repository.fullName}</Link>
        <span className="text-slate-400">/</span>
        <h1 className="font-mono text-lg font-semibold text-slate-900">{shortSha(run.sha)}</h1>
      </div>

      <Card title="Run">
        <dl className="grid grid-cols-1 gap-x-6 gap-y-2 text-sm md:grid-cols-2">
          <div><dt className="inline text-slate-600">When: </dt><dd className="inline">{formatTime(run.createdAt)}</dd></div>
          <div><dt className="inline text-slate-600">Branch: </dt><dd className="inline">{run.branch ?? '–'}</dd></div>
          <div><dt className="inline text-slate-600">Workflow run: </dt><dd className="inline">{run.runId} (attempt {run.runAttempt})</dd></div>
          <div><dt className="inline text-slate-600">Tests: </dt><dd className="inline"><RunOutcome run={run} /></dd></div>
          <div className="md:col-span-2"><dt className="inline text-slate-600">TestPilot said: </dt><dd className="inline">{run.decision}. {data.reasonText}</dd></div>
        </dl>
      </Card>

      <AnalysisCard analysis={data.analysis} />

      <Card title="Shadow selectors">
        {data.shadow.length === 0 ? (
          <p className="text-slate-600">Not computed yet.</p>
        ) : (
          <Table headers={['Selector', 'Would have run', 'Missed failing classes']}>
            {data.shadow.map((s) => (
              <tr key={s.score.selector} className="border-b border-slate-100 last:border-0 align-top">
                <td className="py-2 pr-4">{selectorName(s.score.selector)}</td>
                <td className="py-2 pr-4">{shadowText(s.score)}</td>
                <td className="py-2 pr-4">
                  {!s.score.evaluated ? (
                    '–'
                  ) : s.missedTests.length === 0 ? (
                    <Status kind="good" label="None" />
                  ) : (
                    <div className="space-y-1">
                      <Status kind="critical" label={`${s.missedTests.length} missed`} />
                      <ul className="ml-5 list-disc font-mono text-xs">
                        {s.missedTests.map((t) => (
                          <li key={t}>{t}</li>
                        ))}
                      </ul>
                    </div>
                  )}
                </td>
              </tr>
            ))}
          </Table>
        )}
      </Card>

      {data.shadow.filter((s) => s.model).map((s) => (
        <ModelCard key={s.score.selector} shadow={s} />
      ))}

      <Card title={`Test classes (${data.classes.length})`}>
        {data.classes.length === 0 ? (
          <p className="text-slate-600">No results uploaded for this run.</p>
        ) : (
          <Table headers={['Outcome', 'Test class', 'Tests', 'Time']}>
            {data.classes.map((c) => (
              <tr key={c.className} className="border-b border-slate-100 last:border-0">
                <td className="py-2 pr-4">
                  {c.outcome === 'FAILED' ? (
                    <Status kind="critical" label={`Failed (${c.failedTests})`} />
                  ) : c.outcome === 'PASSED' ? (
                    <Status kind="good" label="Passed" />
                  ) : (
                    <Status kind="neutral" label="Skipped" />
                  )}
                </td>
                <td className="py-2 pr-4 font-mono text-xs">{c.className}</td>
                <td className="py-2 pr-4">{c.tests}</td>
                <td className="py-2 pr-4">{formatDuration(c.durationMs)}</td>
              </tr>
            ))}
          </Table>
        )}
      </Card>
    </div>
  )
}
