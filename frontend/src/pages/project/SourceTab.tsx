import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api'
import { ErrorAlert, Loading } from '../../components/Alert'
import { shortSha } from '../../format'
import type { Project, SourceTree } from '../../types'

interface FileContent {
  path: string
  commitSha: string
  content: string
  githubUrl: string
  blameUrl: string
}

/** The complete current source code, read from GitHub at one exact commit. */
export function SourceTab({ project, refreshKey }: { project: Project; refreshKey: number }) {
  const [tree, setTree] = useState<SourceTree | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [filter, setFilter] = useState('')
  const [file, setFile] = useState<FileContent | null>(null)
  const [fileError, setFileError] = useState<unknown>(null)
  const [loadingFile, setLoadingFile] = useState(false)

  useEffect(() => {
    setTree(null)
    setError(null)
    api<SourceTree>(`/api/projects/${project.id}/tree`).then(setTree, setError)
  }, [project.id, refreshKey])

  const files = useMemo(
    () => (tree?.files ?? []).filter((f) => f.path.toLowerCase().includes(filter.toLowerCase())),
    [tree, filter],
  )

  const open = async (path: string) => {
    if (!tree) return
    setLoadingFile(true)
    setFileError(null)
    try {
      setFile(await api<FileContent>(`/api/projects/${project.id}/file?path=${encodeURIComponent(path)}&ref=${tree.commitSha}`))
    } catch (e) {
      setFileError(e)
      setFile(null)
    } finally {
      setLoadingFile(false)
    }
  }

  if (error) return <ErrorAlert error={error} />
  if (!tree) return <Loading what="source code from GitHub" />
  return (
    <>
      <p className="text-secondary">
        {tree.files.length} files at commit{' '}
        <a className="text-mono" href={tree.githubUrl} target="_blank" rel="noreferrer">{shortSha(tree.commitSha)}</a>{' '}
        (the latest update TestPilot received, or the head of <code>{project.defaultBranch}</code>).
        {tree.truncated && ' GitHub returned only part of this very large repository.'}
      </p>
      <div className="row g-3">
        <div className="col-lg-4">
          <div className="card">
            <div className="card-header bg-white">
              <label htmlFor="file-filter" className="visually-hidden">Filter files</label>
              <input id="file-filter" className="form-control form-control-sm" placeholder="Filter files, e.g. Service.java"
                value={filter} onChange={(e) => setFilter(e.target.value)} />
            </div>
            <div className="list-group list-group-flush file-list">
              {files.map((f) => (
                <button key={f.path} type="button"
                  className={`list-group-item list-group-item-action py-1 ${file?.path === f.path ? 'active' : ''}`}
                  onClick={() => open(f.path)}>
                  {f.path}
                </button>
              ))}
              {files.length === 0 && <div className="list-group-item text-secondary small">No files match.</div>}
            </div>
          </div>
        </div>
        <div className="col-lg-8">
          <ErrorAlert error={fileError} />
          {loadingFile && <Loading what="file" />}
          {!loadingFile && file && (
            <div className="card">
              <div className="card-header bg-white d-flex align-items-center gap-2">
                <span className="text-mono small text-truncate">{file.path}</span>
                <a className="btn btn-outline-secondary btn-sm ms-auto text-nowrap" href={file.blameUrl} target="_blank" rel="noreferrer">Blame</a>
                <a className="btn btn-outline-primary btn-sm text-nowrap" href={file.githubUrl} target="_blank" rel="noreferrer">View on GitHub</a>
              </div>
              <pre className="code-view p-2">
                {file.content.split('\n').map((line, i) => (
                  <div key={i}>
                    <span className="ln">{i + 1}</span>
                    {line}
                  </div>
                ))}
              </pre>
            </div>
          )}
          {!loadingFile && !file && !fileError && (
            <div className="card"><div className="card-body text-secondary">Select a file to view its code.</div></div>
          )}
        </div>
      </div>
    </>
  )
}
