import type { ReactNode } from 'react'
import type { Stage } from '../api/dashboard'
import { ApiError } from '../api/http'

export function Card({ title, children, aside }: { title?: string; children: ReactNode; aside?: ReactNode }) {
  return (
    <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      {(title || aside) && (
        <div className="mb-4 flex items-baseline justify-between gap-4">
          {title && <h2 className="text-lg font-semibold text-slate-900">{title}</h2>}
          {aside}
        </div>
      )}
      {children}
    </section>
  )
}

/** A headline number: label, value, and an optional plain-words note. */
export function StatTile({ label, value, note }: { label: string; value: string; note?: string }) {
  return (
    <div className="rounded-lg border border-slate-200 p-4">
      <div className="text-sm text-slate-600">{label}</div>
      <div className="mt-1 text-2xl font-semibold text-slate-900">{value}</div>
      {note && <div className="mt-1 text-xs text-slate-500">{note}</div>}
    </div>
  )
}

// Status colors (reserved for state, never for series): always shown with an icon and a word.
const STATUS = {
  good: { color: '#0aac23', icon: '✓' },
  critical: { color: '#dc3c3d', icon: '✕' },
  neutral: { color: '#94a3b8', icon: '–' },
} as const

export function Status({ kind, label }: { kind: keyof typeof STATUS; label: string }) {
  const { color, icon } = STATUS[kind]
  return (
    <span className="inline-flex items-center gap-1.5 whitespace-nowrap text-slate-800">
      <span
        aria-hidden
        className="inline-flex h-4 w-4 items-center justify-center rounded-full text-[10px] font-bold text-white"
        style={{ backgroundColor: color }}
      >
        {icon}
      </span>
      {label}
    </span>
  )
}

const STAGE_TEXT: Record<Stage, string> = {
  learning: 'Learning',
  shadow: 'Shadow mode',
  disabled: 'Turned off',
}

export function StageBadge({ stage }: { stage: Stage }) {
  return (
    <span className="rounded-full border border-slate-300 px-2 py-0.5 text-xs font-medium text-slate-700">
      {STAGE_TEXT[stage]}
    </span>
  )
}

export function Loading() {
  return <p className="text-slate-500">Loading…</p>
}

export function ErrorBox({ error }: { error: unknown }) {
  const text =
    error instanceof ApiError && error.status === 404
      ? 'Not found, or you don’t have access to it on GitHub.'
      : `Something went wrong (${error instanceof Error ? error.message : 'unknown error'}).`
  return <p className="rounded-lg border border-rose-200 bg-rose-50 p-4 text-slate-800">{text}</p>
}

/** A compact table with a header row; cells are given per row. */
export function Table({ headers, children }: { headers: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead>
          <tr className="border-b border-slate-200 text-slate-600">
            {headers.map((h) => (
              <th key={h} scope="col" className="py-2 pr-4 font-medium">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="text-slate-800">{children}</tbody>
      </table>
    </div>
  )
}
