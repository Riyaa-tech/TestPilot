import { useEffect, useState } from 'react'
import { api } from '../../api'
import { ErrorAlert, Loading } from '../../components/Alert'
import { dateTime, shortSha, simpleName } from '../../format'
import type { Project, TestSuite } from '../../types'

/** The complete test suite from GitHub. Test files open on GitHub. */
export function TestsTab({ project, refreshKey }: { project: Project; refreshKey: number }) {
  const [suite, setSuite] = useState<TestSuite | null>(null)
  const [error, setError] = useState<unknown>(null)
  useEffect(() => {
    setSuite(null)
    setError(null)
    api<TestSuite>(`/api/projects/${project.id}/tests`).then(setSuite, setError)
  }, [project.id, refreshKey])

  if (error) return <ErrorAlert error={error} />
  if (!suite) return <Loading what="test suite from GitHub" />
  return (
    <>
      <p className="text-secondary">
        {suite.tests.length} test classes at commit <span className="text-mono">{shortSha(suite.commitSha)}</span>.
        "Open on GitHub" shows the test file at exactly this commit.
      </p>
      <div className="card">
        <table className="table mb-0 align-middle">
          <thead className="table-light">
            <tr>
              <th scope="col" className="ps-3">Test class</th>
              <th scope="col">File</th>
              <th scope="col">Times selected</th>
              <th scope="col">Last selected</th>
              <th scope="col" />
            </tr>
          </thead>
          <tbody>
            {suite.tests.map((t) => (
              <tr key={t.path}>
                <td className="ps-3 fw-semibold" title={t.testClass}>{simpleName(t.testClass)}</td>
                <td className="text-mono small">{t.path}</td>
                <td>{t.timesSelected}</td>
                <td className="text-nowrap">{dateTime(t.lastSelectedAt)}</td>
                <td className="text-end pe-3">
                  <a className="btn btn-outline-primary btn-sm" href={t.githubUrl} target="_blank" rel="noreferrer">Open on GitHub</a>
                </td>
              </tr>
            ))}
            {suite.tests.length === 0 && (
              <tr><td colSpan={5} className="text-secondary ps-3">No test files found under src/test/.</td></tr>
            )}
          </tbody>
        </table>
      </div>
    </>
  )
}
