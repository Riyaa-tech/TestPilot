import type { Mode } from '../types'

const STYLE: Record<Mode, { cls: string; label: string; title: string }> = {
  SELECTIVE: { cls: 'text-bg-success', label: 'Selective', title: 'Only tests the model is confident about' },
  EXPANDED: {
    cls: 'text-bg-warning',
    label: 'Expanded',
    title: 'Low model confidence: tests added by dependency analysis',
  },
  FULL: { cls: 'text-bg-secondary', label: 'Full suite', title: 'Every test ran (last resort)' },
  NONE: { cls: 'text-bg-light border', label: 'No tests', title: 'Nothing that tests can observe changed' },
}

export function ModeBadge({ mode }: { mode: Mode }) {
  const s = STYLE[mode] ?? STYLE.FULL
  return (
    <span className={`badge ${s.cls}`} title={s.title}>
      {s.label}
    </span>
  )
}
