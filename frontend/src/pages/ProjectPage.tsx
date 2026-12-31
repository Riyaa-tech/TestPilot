import { useCallback, useEffect, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import { api } from '../api'
import { ErrorAlert, Loading } from '../components/Alert'
import { dateTime } from '../format'
import type { Project, Update } from '../types'
import { useUpdateEvents } from '../useUpdateEvents'
import { HistoryTab } from './project/HistoryTab'
import { SelectionsTab } from './project/SelectionsTab'
import { SetupTab } from './project/SetupTab'
import { SourceTab } from './project/SourceTab'
import { TestsTab } from './project/TestsTab'

const TABS = [
  { id: 'history', label: 'Update history' },
  { id: 'selections', label: 'Test selections' },
  { id: 'source', label: 'Source code' },
  { id: 'tests', label: 'Test suite' },
  { id: 'setup', label: 'Setup' },
] as const

type TabId = (typeof TABS)[number]['id']

export function ProjectPage() {
  const id = Number(useParams().id)
  const [params, setParams] = useSearchParams()
  const tab = (TABS.some((t) => t.id === params.get('tab')) ? params.get('tab') : 'history') as TabId
  const [project, setProject] = useState<Project | null>(null)
  const [updates, setUpdates] = useState<Update[] | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [refreshKey, setRefreshKey] = useState(0)

  const loadProject = useCallback(() => api<Project>(`/api/projects/${id}`).then(setProject, setError), [id])
  const loadUpdates = useCallback(() => api<Update[]>(`/api/projects/${id}/updates`).then(setUpdates, setError), [id])

  useEffect(() => {
    void loadProject()
    void loadUpdates()
  }, [loadProject, loadUpdates])

  // Live: when the GitHub Action reports a new update, reload the history.
  useUpdateEvents(id, (e) => {
    setNotice(`New code update analysed (${e.mode.toLowerCase()}).`)
    setRefreshKey((k) => k + 1)
    void loadUpdates()
  })

  if (error) return <ErrorAlert error={error} />
  if (!project || !updates) return <Loading what="project" />
  const last = updates[0]
  return (
    <>
      <nav aria-label="breadcrumb">
        <ol className="breadcrumb">
          <li className="breadcrumb-item"><Link to="/projects">Projects</Link></li>
          <li className="breadcrumb-item active" aria-current="page">{project.name}</li>
        </ol>
      </nav>
      <div className="card mb-3">
        <div className="card-body d-flex flex-wrap gap-4 align-items-center">
          <div>
            <h1 className="h4 mb-1">{project.name}</h1>
            <a href={project.repositoryUrl} target="_blank" rel="noreferrer">{project.repositoryUrl}</a>
          </div>
          <dl className="row mb-0 ms-lg-auto small">
            <dt className="col-auto text-secondary fw-normal">Default branch</dt>
            <dd className="col-auto mb-0">{project.defaultBranch}</dd>
            <dt className="col-auto text-secondary fw-normal">Code updates</dt>
            <dd className="col-auto mb-0">{updates.length}</dd>
            <dt className="col-auto text-secondary fw-normal">Last update</dt>
            <dd className="col-auto mb-0">{dateTime(last?.pushedAt ?? last?.receivedAt)}</dd>
          </dl>
        </div>
      </div>
      {notice && (
        <div className="alert alert-info alert-dismissible" role="status">
          {notice}
          <button type="button" className="btn-close" aria-label="Close" onClick={() => setNotice(null)} />
        </div>
      )}
      <ul className="nav nav-tabs mb-3">
        {TABS.map((t) => (
          <li key={t.id} className="nav-item">
            <button type="button" className={`nav-link ${tab === t.id ? 'active' : ''}`}
              aria-current={tab === t.id ? 'page' : undefined} onClick={() => setParams({ tab: t.id })}>
              {t.label}
            </button>
          </li>
        ))}
      </ul>
      {tab === 'history' && <HistoryTab project={project} updates={updates} />}
      {tab === 'selections' && <SelectionsTab project={project} updates={updates} />}
      {tab === 'source' && <SourceTab project={project} refreshKey={refreshKey} />}
      {tab === 'tests' && <TestsTab project={project} refreshKey={refreshKey} />}
      {tab === 'setup' && <SetupTab project={project} onChanged={loadProject} />}
    </>
  )
}
