import type { Project } from '../types'

/** Shown once after creating a project or rotating its token. */
export function TokenNotice({ project, onClose }: { project: Project; onClose: () => void }) {
  return (
    <div className="alert alert-success" role="status">
      <div className="d-flex">
        <h2 className="h6 mb-2">Project token for {project.name}</h2>
        <button type="button" className="btn-close ms-auto" aria-label="Close" onClick={onClose} />
      </div>
      <p className="mb-2">
        Copy this token now; it is shown only once. In the GitHub repository's settings, add it as the Actions secret{' '}
        <code>TESTPILOT_TOKEN</code>.
      </p>
      <input className="form-control text-mono" readOnly value={project.token ?? ''} onFocus={(e) => e.target.select()} aria-label="Project token" />
    </div>
  )
}
