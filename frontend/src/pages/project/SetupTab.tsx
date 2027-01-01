import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../../api'
import { ErrorAlert, Loading } from '../../components/Alert'
import { CopyButton } from '../../components/CopyButton'
import { TokenNotice } from '../../components/TokenNotice'
import { dateTime } from '../../format'
import type { Project, WorkflowPreview } from '../../types'

const ERRORS: Record<string, string> = {
  'wrong-account': 'GitHub authorized a different GitHub account than the one you are signed in with. Nothing was changed.',
  'no-access':
    'GitHub did not allow writing to this repository. You need write access; for a private repository the server must ask for the "repo" scope (GITHUB_INSTALL_SCOPES).',
  protected: 'The default branch is protected, so TestPilot could not commit to it. Choose "Open a pull request" instead.',
  'github-auth': 'GitHub did not accept the authorization. Please try again.',
  'not-configured': 'This TestPilot server has no public https:// address set (TESTPILOT_PUBLIC_URL), so GitHub could not reach it.',
  failed: 'GitHub refused the change. Please try again, or use "Open a pull request".',
}

/**
 * Connects the repository to TestPilot. Recommended: one click, and TestPilot writes the workflow
 * file into the repository itself (commit or pull request). No secret is needed.
 */
export function SetupTab({ project, onChanged }: { project: Project; onChanged: () => void }) {
  const [params, setParams] = useSearchParams()
  const [preview, setPreview] = useState<WorkflowPreview | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [mode, setMode] = useState<'commit' | 'pr'>('commit')
  const [rotated, setRotated] = useState<Project | null>(null)
  const result = params.get('workflow')
  const reason = params.get('reason')

  useEffect(() => {
    api<WorkflowPreview>(`/api/projects/${project.id}/workflow`).then(setPreview, setError)
  }, [project.id])

  useEffect(() => {
    if (result) onChanged()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [result])

  const dismiss = () => setParams({ tab: 'setup' })

  const rotate = async () => {
    if (!window.confirm('Create a new project token? The current token stops working immediately.')) return
    try {
      setRotated(await api<Project>(`/api/projects/${project.id}/token`, { method: 'POST' }))
      onChanged()
    } catch (e) {
      setError(e)
    }
  }

  const installed = project.workflowStatus === 'COMMITTED'
  const prOpen = project.workflowStatus === 'PULL_REQUEST'

  return (
    <div className="row g-4">
      <div className="col-lg-8">
        {result === 'installed' && (
          <div className="alert alert-success alert-dismissible" role="status">
            The TestPilot workflow was committed to <strong>{project.repository}</strong>. The next push runs only the selected tests.
            <button type="button" className="btn-close" aria-label="Close" onClick={dismiss} />
          </div>
        )}
        {result === 'pr' && (
          <div className="alert alert-success alert-dismissible" role="status">
            A pull request with the TestPilot workflow was opened. Merge it on GitHub to turn TestPilot on.
            <button type="button" className="btn-close" aria-label="Close" onClick={dismiss} />
          </div>
        )}
        {result === 'error' && (
          <div className="alert alert-danger alert-dismissible" role="alert">
            {ERRORS[reason ?? ''] ?? ERRORS.failed}
            <button type="button" className="btn-close" aria-label="Close" onClick={dismiss} />
          </div>
        )}
        <ErrorAlert error={error} />

        <div className="card mb-4">
          <div className="card-body">
            <div className="d-flex align-items-start gap-3">
              <div>
                <h2 className="h5 mb-1">Connect {project.repository}</h2>
                <p className="text-secondary mb-3">
                  TestPilot adds one workflow file to the repository for you. After that, every push sends the code update to
                  TestPilot before the tests run, and GitHub Actions runs only the selected tests. No secrets or manual files needed.
                </p>
              </div>
              {(installed || prOpen) && (
                <span className={`badge ms-auto ${installed ? 'text-bg-success' : 'text-bg-warning'}`}>
                  {installed ? 'Installed' : 'Pull request open'}
                </span>
              )}
            </div>

            {(installed || prOpen) && project.workflowUrl && (
              <p className="small">
                {installed ? 'Installed' : 'Pull request opened'} {dateTime(project.workflowUpdatedAt)}:{' '}
                <a href={project.workflowUrl} target="_blank" rel="noreferrer">{installed ? 'view the commit on GitHub' : 'open the pull request'}</a>
              </p>
            )}

            {!preview && !error && <Loading what="workflow" />}
            {preview?.problem && <div className="alert alert-warning">{preview.problem}</div>}
            {preview && !preview.problem && (
              <>
                <fieldset className="mb-3">
                  <legend className="form-label fs-6 mb-2">How should TestPilot add it?</legend>
                  <div className="form-check">
                    <input className="form-check-input" type="radio" name="mode" id="mode-commit" checked={mode === 'commit'}
                      onChange={() => setMode('commit')} />
                    <label className="form-check-label" htmlFor="mode-commit">
                      Commit directly to <code>{project.defaultBranch}</code> (fastest)
                    </label>
                  </div>
                  <div className="form-check">
                    <input className="form-check-input" type="radio" name="mode" id="mode-pr" checked={mode === 'pr'}
                      onChange={() => setMode('pr')} />
                    <label className="form-check-label" htmlFor="mode-pr">
                      Open a pull request (for protected branches, or to review it first)
                    </label>
                  </div>
                </fieldset>
                <a className="btn btn-primary" href={`/api/projects/${project.id}/workflow/install?mode=${mode}`}>
                  {installed || prOpen ? 'Reinstall workflow' : 'Install workflow'}
                </a>
                <p className="small text-secondary mt-2 mb-0">
                  GitHub asks you to allow <code>{preview.scopes.join(', ')}</code> once. TestPilot uses that permission only to
                  write <code>{preview.path}</code> and forgets it immediately.
                </p>
              </>
            )}
          </div>
        </div>

        {preview && (
          <details className="card">
            <summary className="card-header bg-white">The file TestPilot installs ({preview.path})</summary>
            <div className="card-body">
              <div className="d-flex justify-content-end mb-2">
                <CopyButton text={preview.content} label="Copy file" />
              </div>
              <pre className="code-view border rounded p-3 mb-0">{preview.content}</pre>
              <p className="small text-secondary mt-2 mb-0">
                If your repository already has a workflow that runs every test on each push, remove it or run it on a schedule
                (for example nightly) as a safety net.
              </p>
            </div>
          </details>
        )}
      </div>

      <div className="col-lg-4">
        <div className="card">
          <div className="card-body">
            <h2 className="h6">Project token (manual setup only)</h2>
            <p className="small text-secondary">
              The installed workflow doesn't need this. Use a token only if you call the TestPilot Action from your own
              workflow without <code>id-token: write</code>.
            </p>
            <p className="mb-2">Current token: <code>{project.tokenHint}</code></p>
            {rotated && <TokenNotice project={rotated} onClose={() => setRotated(null)} />}
            <button type="button" className="btn btn-outline-danger btn-sm" onClick={rotate}>Create a new token</button>
          </div>
        </div>
      </div>
    </div>
  )
}
