import type { Project } from '../types'
import { CopyButton } from './CopyButton'

/** Shown once after creating a project or creating a new token. */
export function TokenNotice({ project, onClose }: { project: Project; onClose: () => void }) {
  const token = project.token ?? ''
  return (
    <div className="alert alert-success" role="status">
      <div className="d-flex">
        <h2 className="h6 mb-2">Project token for {project.name}</h2>
        <button type="button" className="btn-close ms-auto" aria-label="Close" onClick={onClose} />
      </div>
      <p className="mb-2">
        Copy this token now; it is shown only once. You need it only for a manual setup (the workflow TestPilot installs
        needs no token). Store it as the GitHub Actions secret <code>TESTPILOT_TOKEN</code>.
      </p>
      <label htmlFor={`token-${project.id}`} className="visually-hidden">Project token</label>
      <div className="input-group flex-wrap">
        <input
          id={`token-${project.id}`}
          className="form-control text-mono"
          readOnly
          value={token}
          onFocus={(e) => e.target.select()}
        />
        <CopyButton text={token} label="Copy token" />
      </div>
    </div>
  )
}
