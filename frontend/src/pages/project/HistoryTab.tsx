import { Fragment, useState } from 'react'
import { ModeBadge } from '../../components/ModeBadge'
import { dateTime, githubLinks, shortSha } from '../../format'
import type { Project, Update } from '../../types'

const STATUS_LABEL = { ADDED: 'Added', DELETED: 'Deleted', MODIFIED: 'Modified', RENAMED: 'Renamed' }

/** Every code update: when, which commit, who, what changed, with GitHub and blame links. */
export function HistoryTab({ project, updates }: { project: Project; updates: Update[] }) {
  const [open, setOpen] = useState<number | null>(null)
  const gh = githubLinks(project.repositoryUrl)
  if (updates.length === 0) return <EmptyHistory />
  return (
    <div className="card">
      <table className="table mb-0 align-middle">
        <thead className="table-light">
          <tr>
            <th scope="col" className="ps-3">Pushed</th>
            <th scope="col">Commit</th>
            <th scope="col">Author</th>
            <th scope="col">Message</th>
            <th scope="col">Files</th>
            <th scope="col">Tests</th>
            <th scope="col" />
          </tr>
        </thead>
        <tbody>
          {updates.map((u) => (
            <Fragment key={u.id}>
              <tr>
                <td className="ps-3 text-nowrap">{dateTime(u.pushedAt ?? u.receivedAt)}</td>
                <td>
                  <a className="text-mono" href={gh.commit(u.afterSha)} target="_blank" rel="noreferrer">
                    {shortSha(u.afterSha)}
                  </a>
                  {u.commits.length > 1 && <span className="text-secondary small"> ({u.commits.length} commits)</span>}
                </td>
                <td>{u.author ?? '–'}</td>
                <td className="text-truncate" style={{ maxWidth: '22rem' }} title={u.message ?? ''}>{u.message ?? '–'}</td>
                <td>{u.changedFiles.length}</td>
                <td className="text-nowrap">
                  {u.selection.selectedCount}/{u.selection.totalTests} <ModeBadge mode={u.selection.mode} />
                </td>
                <td className="text-end pe-3">
                  <button type="button" className="btn btn-link btn-sm" aria-expanded={open === u.id}
                    onClick={() => setOpen(open === u.id ? null : u.id)}>
                    {open === u.id ? 'Hide details' : 'Details'}
                  </button>
                </td>
              </tr>
              {open === u.id && (
                <tr>
                  <td colSpan={7} className="bg-light px-3">
                    <UpdateDetails project={project} update={u} />
                  </td>
                </tr>
              )}
            </Fragment>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function UpdateDetails({ project, update }: { project: Project; update: Update }) {
  const gh = githubLinks(project.repositoryUrl)
  const blameByPath = new Map(update.blame.map((b) => [b.path, b.commits]))
  return (
    <div className="py-2">
      <div className="row g-4">
        <div className="col-lg-7">
          <h3 className="h6">Changed files</h3>
          <table className="table table-sm bg-white border mb-2">
            <thead>
              <tr>
                <th scope="col">File</th>
                <th scope="col">Change</th>
                <th scope="col">Lines</th>
                <th scope="col">GitHub</th>
              </tr>
            </thead>
            <tbody>
              {update.changedFiles.map((f) => (
                <tr key={f.path}>
                  <td className="text-mono small">{f.path}</td>
                  <td className="small">{STATUS_LABEL[f.status]}</td>
                  <td className="small text-nowrap">
                    <span className="text-success">+{f.added}</span> <span className="text-danger">−{f.removed}</span>
                  </td>
                  <td className="small text-nowrap">
                    {f.status !== 'DELETED' && (
                      <>
                        <a href={gh.blob(update.afterSha, f.path)} target="_blank" rel="noreferrer">View</a>
                        {' · '}
                        <a href={gh.blame(update.afterSha, f.path)} target="_blank" rel="noreferrer">Blame</a>
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="small text-secondary mb-0">
            Blame links open GitHub's blame view at exactly this update's commit ({shortSha(update.afterSha)}).
          </p>
        </div>
        <div className="col-lg-5">
          <h3 className="h6">Commits in this push</h3>
          <ul className="list-unstyled small mb-3">
            {update.commits.map((c) => (
              <li key={c.sha} className="mb-1">
                <a className="text-mono" href={gh.commit(c.sha)} target="_blank" rel="noreferrer">{shortSha(c.sha)}</a>{' '}
                {c.message} <span className="text-secondary">– {c.author}, {dateTime(c.date)}</span>
              </li>
            ))}
          </ul>
          <h3 className="h6">Who last changed these lines before (git blame)</h3>
          {update.blame.length === 0 ? (
            <p className="small text-secondary">No earlier lines were changed (new files or additions only).</p>
          ) : (
            <ul className="list-unstyled small">
              {[...blameByPath.entries()].map(([path, commits]) => (
                <li key={path} className="mb-2">
                  <div className="text-mono">{path.split('/').pop()}</div>
                  {commits.map((c) => (
                    <div key={c.sha} className="ms-2">
                      <a className="text-mono" href={gh.commit(c.sha)} target="_blank" rel="noreferrer">{shortSha(c.sha)}</a>{' '}
                      {c.author}, {dateTime(c.time)} – {c.lines} line{c.lines === 1 ? '' : 's'} ("{c.summary}")
                    </div>
                  ))}
                </li>
              ))}
            </ul>
          )}
          {update.beforeSha && (
            <a className="small" href={`${project.repositoryUrl}/compare/${update.beforeSha}...${update.afterSha}`} target="_blank" rel="noreferrer">
              Compare {shortSha(update.beforeSha)}…{shortSha(update.afterSha)} on GitHub
            </a>
          )}
        </div>
      </div>
    </div>
  )
}

export function EmptyHistory() {
  return (
    <div className="card">
      <div className="card-body text-center py-5">
        <h2 className="h5">No code updates yet</h2>
        <p className="text-secondary mb-0">
          Updates appear here when the GitHub Actions workflow with the TestPilot step runs. See the <strong>Setup</strong> tab.
        </p>
      </div>
    </div>
  )
}
