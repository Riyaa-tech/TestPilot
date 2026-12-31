import { SelectionRecord } from '../../components/SelectionRecord'
import { githubLinks } from '../../format'
import type { Project, Update } from '../../types'
import { EmptyHistory } from './HistoryTab'

export function SelectionsTab({ project, updates }: { project: Project; updates: Update[] }) {
  if (updates.length === 0) return <EmptyHistory />
  const gh = githubLinks(project.repositoryUrl)
  const selected = updates.reduce((n, u) => n + u.selection.selectedCount, 0)
  const total = updates.reduce((n, u) => n + u.selection.totalTests, 0)
  return (
    <>
      <p className="text-secondary">
        {updates.length} updates: {selected} of {total} test-class runs selected
        {total > 0 && ` (${Math.round((100 * selected) / total)}% of the full suite)`}. Open a record to see each selected
        test, why it was selected and the model's confidence.
      </p>
      {updates.map((u) => (
        <SelectionRecord key={u.id} update={u} testUrl={(path) => gh.blob(u.afterSha, path)} />
      ))}
    </>
  )
}
