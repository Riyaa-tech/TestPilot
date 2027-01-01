import { useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { api } from '../api'
import { ErrorAlert, Loading } from '../components/Alert'
import { TokenNotice } from '../components/TokenNotice'
import { dateTime } from '../format'
import type { GitHubRepo, Project } from '../types'

/** All projects of the signed-in user, and a form to add one. */
export function ProjectsPage() {
  const [projects, setProjects] = useState<Project[] | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [showForm, setShowForm] = useState(false)
  const [created, setCreated] = useState<Project | null>(null)
  const [form, setForm] = useState({ name: '', repositoryUrl: '', defaultBranch: 'main' })
  const [formError, setFormError] = useState<unknown>(null)
  const [repos, setRepos] = useState<GitHubRepo[] | null>(null)
  const [reposError, setReposError] = useState(false)

  const load = () => api<Project[]>('/api/projects').then(setProjects, setError)
  useEffect(() => {
    void load()
  }, [])

  // The user's GitHub repositories, to pick from (loaded when the form opens).
  useEffect(() => {
    if (!showForm || repos !== null) return
    api<GitHubRepo[]>('/api/github/repos').then(setRepos, () => {
      setRepos([])
      setReposError(true)
    })
  }, [showForm, repos])

  const pick = (fullName: string) => {
    const repo = repos?.find((r) => r.fullName === fullName)
    if (!repo) return
    setForm({
      name: form.name || repo.fullName.split('/')[1],
      repositoryUrl: repo.htmlUrl,
      defaultBranch: repo.defaultBranch,
    })
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setFormError(null)
    try {
      const p = await api<Project>('/api/projects', { method: 'POST', body: form })
      setCreated(p)
      setShowForm(false)
      setRepos(null)
      setForm({ name: '', repositoryUrl: '', defaultBranch: 'main' })
      void load()
    } catch (err) {
      setFormError(err)
    }
  }

  return (
    <>
      <div className="d-flex align-items-center mb-3">
        <div>
          <h1 className="h4 mb-0">Projects</h1>
          <p className="text-secondary mb-0">The GitHub repositories you work on with TestPilot.</p>
        </div>
        <button type="button" className="btn btn-primary ms-auto" onClick={() => setShowForm(!showForm)}>
          {showForm ? 'Cancel' : 'Add project'}
        </button>
      </div>

      {created && <TokenNotice project={created} onClose={() => setCreated(null)} />}

      {showForm && (
        <div className="card mb-4">
          <div className="card-body">
            <h2 className="h6">Add a project</h2>
            <ErrorAlert error={formError} />
            <form className="row g-3" onSubmit={submit}>
              <div className="col-12">
                <label htmlFor="prepo" className="form-label">Your GitHub repositories</label>
                <select id="prepo" className="form-select" defaultValue="" onChange={(e) => pick(e.target.value)}
                  disabled={!repos || repos.length === 0}>
                  <option value="" disabled>
                    {repos === null ? 'Loading your repositories…' : repos.length ? 'Choose a repository' : 'No repositories found'}
                  </option>
                  {repos?.map((r) => (
                    <option key={r.fullName} value={r.fullName}>
                      {r.fullName}{r.private ? ' (private)' : ''}{r.canPush ? '' : ' (read only)'}
                    </option>
                  ))}
                </select>
                <div className="form-text">
                  {reposError ? 'GitHub could not list your repositories; enter the URL below.' : 'Or enter any repository URL below.'}
                </div>
              </div>
              <div className="col-md-4">
                <label htmlFor="pname" className="form-label">Project name</label>
                <input id="pname" className="form-control" required value={form.name}
                  onChange={(e) => setForm({ ...form, name: e.target.value })} placeholder="Online shop" />
              </div>
              <div className="col-md-5">
                <label htmlFor="purl" className="form-label">GitHub repository URL</label>
                <input id="purl" className="form-control" required value={form.repositoryUrl}
                  onChange={(e) => setForm({ ...form, repositoryUrl: e.target.value })}
                  placeholder="https://github.com/owner/repository" />
              </div>
              <div className="col-md-3">
                <label htmlFor="pbranch" className="form-label">Default branch</label>
                <input id="pbranch" className="form-control" value={form.defaultBranch}
                  onChange={(e) => setForm({ ...form, defaultBranch: e.target.value })} />
              </div>
              <div className="col-12">
                <button type="submit" className="btn btn-primary">Create project</button>
              </div>
            </form>
          </div>
        </div>
      )}

      <ErrorAlert error={error} />
      {projects === null && !error && <Loading what="projects" />}
      {projects?.length === 0 && (
        <div className="card">
          <div className="card-body text-center py-5">
            <h2 className="h5">No projects yet</h2>
            <p className="text-secondary">Add a project for one of your GitHub repositories, then install the TestPilot workflow from its Setup tab.</p>
          </div>
        </div>
      )}
      {projects && projects.length > 0 && (
        <div className="card">
          <table className="table table-hover mb-0 align-middle">
            <thead className="table-light">
              <tr>
                <th scope="col" className="ps-3">Project</th>
                <th scope="col">GitHub repository</th>
                <th scope="col">Code updates</th>
                <th scope="col">Last update</th>
              </tr>
            </thead>
            <tbody>
              {projects.map((p) => (
                <tr key={p.id}>
                  <td className="ps-3">
                    <Link to={`/projects/${p.id}`} className="fw-semibold">{p.name}</Link>
                  </td>
                  <td>
                    <a href={p.repositoryUrl} target="_blank" rel="noreferrer">{p.repositoryUrl}</a>
                  </td>
                  <td>{p.updateCount ?? 0}</td>
                  <td>{dateTime(p.lastUpdateAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  )
}
