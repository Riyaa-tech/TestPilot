import type { RunItem } from '../api/dashboard'
import { Status } from './ui'

export function RunOutcome({ run }: { run: RunItem }) {
  if (!run.result) {
    return <Status kind="neutral" label="No results yet" />
  }
  return run.result.failed > 0 ? (
    <Status kind="critical" label={`${run.result.failed} of ${run.result.tests} failed`} />
  ) : (
    <Status kind="good" label={`${run.result.tests} passed`} />
  )
}
