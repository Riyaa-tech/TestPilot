import { useId, useState } from 'react'
import { dateTime, percent, shortSha, simpleName } from '../format'
import type { Update } from '../types'
import { ModeBadge } from './ModeBadge'

const SOURCE_LABEL: Record<string, string> = {
  MODEL: 'ML model',
  DEPENDENCY: 'Dependency analysis',
  CHANGED_TEST: 'Test changed',
  FULL_SUITE: 'Full suite',
}

/**
 * One test selection record: "3 of 15 tests selected", with a dropdown listing each selected test,
 * why it was selected and the model's confidence.
 */
export function SelectionRecord({ update, testUrl }: { update: Update; testUrl: (path: string) => string }) {
  const [open, setOpen] = useState(false)
  const id = useId()
  const s = update.selection
  return (
    <div className="card mb-2">
      <div className="card-body py-2">
        <div className="d-flex flex-wrap align-items-center gap-3">
          <div className="fw-semibold" style={{ minWidth: '11rem' }}>
            {s.selectedCount} of {s.totalTests} tests selected
          </div>
          <ModeBadge mode={s.mode} />
          <span className="text-secondary small">
            Commit <span className="text-mono">{shortSha(update.afterSha)}</span> · {dateTime(update.pushedAt ?? update.receivedAt)}
          </span>
          {update.results && (
            <span className={`small ${update.results.failed ? 'text-danger' : 'text-success'}`}>
              {update.results.tests} test{update.results.tests === 1 ? '' : 's'} ran, {update.results.failed} failed
            </span>
          )}
          <button
            type="button"
            className="btn btn-outline-primary btn-sm ms-auto"
            aria-expanded={open}
            aria-controls={id}
            onClick={() => setOpen(!open)}
          >
            {open ? 'Hide selected tests ▴' : 'Show selected tests ▾'}
          </button>
        </div>
        <div className="small text-secondary mt-1">{s.reason}</div>
      </div>
      {open && (
        <div id={id} className="border-top">
          {s.tests.length === 0 ? (
            <p className="m-3 text-secondary">No tests were selected for this update.</p>
          ) : (
            <table className="table table-sm mb-0 align-middle">
              <thead className="table-light">
                <tr>
                  <th scope="col" className="ps-3">Test class</th>
                  <th scope="col">Reason for selection</th>
                  <th scope="col">Source</th>
                  <th scope="col" style={{ width: '11rem' }}>Confidence</th>
                </tr>
              </thead>
              <tbody>
                {s.tests.map((t) => (
                  <tr key={t.testClass}>
                    <td className="ps-3">
                      {t.path ? (
                        <a href={testUrl(t.path)} target="_blank" rel="noreferrer" title={t.testClass}>
                          {simpleName(t.testClass)}
                        </a>
                      ) : (
                        <span title={t.testClass}>{simpleName(t.testClass)}</span>
                      )}
                    </td>
                    <td className="small">{t.reason}</td>
                    <td className="small text-nowrap">{SOURCE_LABEL[t.source] ?? t.source}</td>
                    <td>
                      <div className="d-flex align-items-center gap-2">
                        <div
                          className="progress confidence"
                          role="progressbar"
                          aria-label={`Confidence ${percent(t.confidence)}`}
                          aria-valuenow={Math.round(t.confidence * 100)}
                          aria-valuemin={0}
                          aria-valuemax={100}
                        >
                          <div className="progress-bar" style={{ width: percent(t.confidence) }} />
                        </div>
                        <span className="small text-nowrap">{percent(t.confidence)}</span>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <div className="small text-secondary px-3 py-2 border-top">Model: {s.modelVersion} · Analysis took {s.durationMs} ms</div>
        </div>
      )}
    </div>
  )
}
