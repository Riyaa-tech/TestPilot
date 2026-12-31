export function ErrorAlert({ error }: { error: unknown }) {
  if (!error) return null
  const message = error instanceof Error ? error.message : String(error)
  return (
    <div className="alert alert-danger" role="alert">
      {message}
    </div>
  )
}

export function Loading({ what }: { what: string }) {
  return (
    <div className="d-flex align-items-center gap-2 text-secondary py-3">
      <div className="spinner-border spinner-border-sm" aria-hidden="true" />
      Loading {what}…
    </div>
  )
}
