import { useQuery } from '@tanstack/react-query'
import { fetchSystemInfo } from '../api/system'

function StatusRow({ label, value, ok }: { label: string; value: string; ok: boolean }) {
  return (
    <div className="flex items-center justify-between border-b border-slate-100 py-2 last:border-0">
      <span className="text-slate-600">{label}</span>
      <span className="flex items-center gap-2 font-medium text-slate-900">
        <span
          aria-hidden
          className={`h-2 w-2 rounded-full ${ok ? 'bg-emerald-500' : 'bg-rose-500'}`}
        />
        {value}
      </span>
    </div>
  )
}

/** Shows whether backend, database and ML service are connected. */
export function SystemStatus() {
  const { data, isPending, isError, error } = useQuery({
    queryKey: ['system-info'],
    queryFn: fetchSystemInfo,
    refetchInterval: 10_000,
  })

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      <h2 className="mb-4 text-lg font-semibold text-slate-900">System status</h2>
      {isPending && <p className="text-slate-500">Checking services…</p>}
      {isError && (
        <StatusRow label="Backend" value={`Unreachable (${(error as Error).message})`} ok={false} />
      )}
      {data && (
        <div>
          <StatusRow label="Backend" value={`Up · v${data.version}`} ok />
          <StatusRow
            label="Database schema"
            value={data.schemaVersion ? `Version ${data.schemaVersion}` : 'Not migrated'}
            ok={data.schemaVersion !== null}
          />
          <StatusRow
            label="ML service"
            value={data.mlService.status === 'UP' ? 'Up' : data.mlService.status}
            ok={data.mlService.status === 'UP'}
          />
          {data.github && (
            <>
              <StatusRow
                label="GitHub App"
                value={data.github.appConfigured ? 'Configured' : 'Not set up'}
                ok={data.github.appConfigured}
              />
              <StatusRow
                label="Webhook secret"
                value={data.github.webhookSecretConfigured ? 'Set' : 'Missing'}
                ok={data.github.webhookSecretConfigured}
              />
              <StatusRow
                label="Sign-in with GitHub"
                value={data.github.loginConfigured ? 'Configured' : 'Not set up'}
                ok={data.github.loginConfigured}
              />
            </>
          )}
        </div>
      )}
    </section>
  )
}
