import { ApiError, getJson } from './http'

// Shapes returned by the backend's read-only dashboard API (DashboardViews.java).

export interface Me {
  login: string
  avatarUrl: string | null
}

export interface AuthConfig {
  loginEnabled: boolean
  loginUrl: string
}

export type Stage = 'learning' | 'shadow' | 'disabled'

export interface RepositoryItem {
  id: number
  fullName: string
  role: 'VIEWER' | 'ADMIN'
  stage: Stage
  fullRuns: number
  fullRunsNeeded: number
  lastRunAt: string | null
}

export interface ShadowSummary {
  selector: string
  evaluatedRuns: number
  runsWithFailures: number
  runsWithAMiss: number
  fullSuiteRuns: number
  failingClassesCaught: number
  failingClassesTotal: number
  timeShare: number | null
}

export interface RunResult {
  runKind: 'FULL' | 'SELECTED'
  tests: number
  failed: number
  skipped: number
  durationMs: number
}

export interface ShadowRun {
  selector: string
  fullSuite: boolean
  picked: number
  evaluated: boolean
  failingClasses: number | null
  caught: number | null
  classesRun: number | null
  classesSelected: number | null
  selectedMs: number | null
  totalMs: number | null
}

export interface RunItem {
  id: number
  createdAt: string
  sha: string
  branch: string | null
  runId: number
  runAttempt: number
  eventName: string | null
  decision: string
  reason: string
  result: RunResult | null
  analysisStatus: 'DONE' | 'NO_BASE' | 'FAILED' | null
  shadow: ShadowRun[]
}

export interface RepositoryPage {
  repository: RepositoryItem
  shadowSummary: ShadowSummary[]
  runs: RunItem[]
  nextBefore: number | null
}

export interface Analysis {
  status: 'DONE' | 'NO_BASE' | 'FAILED'
  baseSha: string | null
  fullSuiteReasons: string[]
  categories: string[]
  filesChanged: number
  impactedTests: string[]
  testClassesFound: number
  analysisMs: number
  error: string | null
}

/** Policy P in shadow mode (selector P_shadow). Never used to choose which tests run. */
export interface ModelAnswer {
  modelVersion: string | null
  decision: 'FULL' | 'EXPANDED' | 'SELECTIVE' | null
  reason: string | null
  testsScored: number
  /** The riskiest test classes first (at most 50). */
  tests: TestRisk[]
}

export interface TestRisk {
  test: string
  probability: number
  selected: boolean
  reasons: string[]
}

export interface ShadowDetail {
  score: ShadowRun
  selectedTests: string[]
  missedTests: string[]
  /** Only for P_shadow. */
  model?: ModelAnswer | null
}

export interface ClassResult {
  className: string
  outcome: 'PASSED' | 'FAILED' | 'SKIPPED'
  tests: number
  failedTests: number
  durationMs: number
}

export interface RunDetail {
  repository: RepositoryItem
  run: RunItem
  reasonText: string
  analysis: Analysis | null
  shadow: ShadowDetail[]
  classes: ClassResult[]
}

/** The signed-in person, or null if nobody is signed in. */
export async function fetchMe(): Promise<Me | null> {
  try {
    return await getJson<Me>('/api/v1/me')
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return null
    }
    throw error
  }
}

export const fetchAuthConfig = () => getJson<AuthConfig>('/api/v1/auth/config')

export const fetchRepositories = () => getJson<RepositoryItem[]>('/api/v1/dashboard/repositories')

export function fetchRepository(id: number, before?: number): Promise<RepositoryPage> {
  const query = before === undefined ? '' : `?before=${before}`
  return getJson<RepositoryPage>(`/api/v1/dashboard/repositories/${id}${query}`)
}

export const fetchRun = (id: number) => getJson<RunDetail>(`/api/v1/dashboard/runs/${id}`)
