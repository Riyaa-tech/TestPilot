import { useState } from 'react'
import { api } from '../../api'
import { ErrorAlert } from '../../components/Alert'
import { TokenNotice } from '../../components/TokenNotice'
import type { Project } from '../../types'

const WORKFLOW = `name: Tests
on:
  push:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
      - uses: riyaa-tech/testpilot/action@main
        with:
          server-url: \${{ vars.TESTPILOT_URL }}
          token: \${{ secrets.TESTPILOT_TOKEN }}`

/** How to connect the repository's GitHub Actions workflow to this project. */
export function SetupTab({ project, onChanged }: { project: Project; onChanged: () => void }) {
  const [rotated, setRotated] = useState<Project | null>(null)
  const [error, setError] = useState<unknown>(null)
  const rotate = async () => {
    if (!window.confirm('Create a new token? The current token stops working immediately.')) return
    try {
      setRotated(await api<Project>(`/api/projects/${project.id}/token`, { method: 'POST' }))
      onChanged()
    } catch (e) {
      setError(e)
    }
  }
  return (
    <div className="row g-4">
      <div className="col-lg-7">
        <div className="card">
          <div className="card-body">
            <h2 className="h6">1. Add the workflow</h2>
            <p>Save this as <code>.github/workflows/tests.yml</code> in <strong>{project.repository}</strong>:</p>
            <pre className="code-view border rounded p-3">{WORKFLOW}</pre>
            <h2 className="h6 mt-4">2. Add the secret and the variable</h2>
            <p className="mb-1">In GitHub: repository <strong>Settings → Secrets and variables → Actions</strong>:</p>
            <ul>
              <li>Secret <code>TESTPILOT_TOKEN</code>: the project token (shown once when the project was created).</li>
              <li>Variable <code>TESTPILOT_URL</code>: this TestPilot server's public address, e.g. <code>{window.location.origin}</code>.</li>
            </ul>
            <h2 className="h6 mt-4">3. Push a change</h2>
            <p className="mb-0">
              On each push, the workflow sends the code update to TestPilot before the tests run and runs only the test
              classes TestPilot selects. If TestPilot can't be reached, every test runs.
            </p>
          </div>
        </div>
      </div>
      <div className="col-lg-5">
        <div className="card">
          <div className="card-body">
            <h2 className="h6">Project token</h2>
            <p>Current token: <code>{project.tokenHint}</code></p>
            <ErrorAlert error={error} />
            {rotated && <TokenNotice project={rotated} onClose={() => setRotated(null)} />}
            <button type="button" className="btn btn-outline-danger" onClick={rotate}>Create a new token</button>
            <p className="small text-secondary mt-2 mb-0">Use this if the token was exposed. Update the GitHub secret afterwards.</p>
          </div>
        </div>
      </div>
    </div>
  )
}
