import type { ShadowRun } from './api/dashboard'

/** 840 → "0.8 s", 125000 → "2 min 5 s". */
export function formatDuration(ms: number): string {
  if (ms < 60_000) {
    return `${(ms / 1000).toFixed(1)} s`
  }
  const minutes = Math.floor(ms / 60_000)
  const seconds = Math.round((ms % 60_000) / 1000)
  return `${minutes} min ${seconds} s`
}

/** 0.8412 → "84%". Missing → "–". */
export function formatShare(share: number | null | undefined): string {
  return share === null || share === undefined ? '–' : `${Math.round(share * 100)}%`
}

/** A model's failure probability for display: 0.4 → "40%", 0.05 → "5.0%", 0.0004 → "<0.1%". */
export function formatRisk(p: number): string {
  if (p < 0.001) {
    return '<0.1%'
  }
  return p < 0.1 ? `${(p * 100).toFixed(1)}%` : `${Math.round(p * 100)}%`
}

export const shortSha = (sha: string) => sha.slice(0, 7)

export function formatTime(iso: string | null): string {
  if (!iso) {
    return '–'
  }
  return new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
}

/** "B2_static" → "B2 static (tests that reach the change)". */
export const SELECTOR_NAMES: Record<string, string> = {
  B2_static: 'Static (tests that reach the change)',
  B2_B3_history: 'Static + recent failures',
  P_shadow: 'Policy P (trained model, research prototype)',
}

export const selectorName = (selector: string) => SELECTOR_NAMES[selector] ?? selector

/** "1 of 2 classes · caught 1 of 1" for one shadow selector on one run. */
export function shadowText(shadow: ShadowRun | undefined): string {
  if (!shadow) {
    return '–'
  }
  if (shadow.fullSuite) {
    return 'All tests (safety rule)'
  }
  if (!shadow.evaluated) {
    return `${shadow.picked} classes picked`
  }
  const caught = shadow.failingClasses ? ` · caught ${shadow.caught} of ${shadow.failingClasses}` : ''
  return `${shadow.classesSelected} of ${shadow.classesRun} classes${caught}`
}
