export interface User {
  id: number
  username: string
  email: string
  githubLogin: string | null
  hasPassword: boolean
  githubTokenInSession?: boolean
}

export interface Project {
  id: number
  name: string
  repository: string
  repositoryUrl: string
  defaultBranch: string
  tokenHint: string
  createdAt: string
  updateCount?: number
  lastUpdateAt?: string | null
  token?: string
}

export type Mode = 'SELECTIVE' | 'EXPANDED' | 'FULL' | 'NONE'

export interface SelectedTest {
  testClass: string
  path: string
  confidence: number
  reason: string
  source: 'MODEL' | 'DEPENDENCY' | 'CHANGED_TEST' | 'FULL_SUITE'
}

export interface Commit {
  sha: string
  author: string
  date: string | null
  message: string
}

export interface ChangedFile {
  path: string
  oldPath: string | null
  status: 'ADDED' | 'DELETED' | 'MODIFIED' | 'RENAMED'
  added: number
  removed: number
}

export interface BlameCommit {
  sha: string
  author: string
  time: string
  summary: string
  lines: number
}

export interface Update {
  id: number
  beforeSha: string | null
  afterSha: string
  branch: string | null
  pushedAt: string | null
  receivedAt: string
  author: string | null
  message: string | null
  commits: Commit[]
  changedFiles: ChangedFile[]
  changedClasses: { name: string; kind: string; methods: string[]; behavioural: boolean; test: boolean }[]
  blame: { path: string; commits: BlameCommit[] }[]
  selection: {
    mode: Mode
    reason: string
    totalTests: number
    selectedCount: number
    modelVersion: string
    durationMs: number
    tests: SelectedTest[]
  }
  results: { classes: number; tests: number; failed: number; timeMs: number } | null
}

export interface SourceTree {
  commitSha: string
  truncated: boolean
  githubUrl: string
  files: { path: string; size: number; githubUrl: string }[]
}

export interface TestSuite {
  commitSha: string
  tests: { testClass: string; path: string; githubUrl: string; timesSelected: number; lastSelectedAt: string | null }[]
}
