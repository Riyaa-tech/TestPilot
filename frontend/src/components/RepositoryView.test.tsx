import { screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BANK, RUN, fakeApi, renderWithQuery } from '../test/fakeApi'
import { RepositoryView } from './RepositoryView'

afterEach(() => vi.unstubAllGlobals())

const SUMMARY = {
  selector: 'B2_static',
  evaluatedRuns: 40,
  runsWithFailures: 3,
  runsWithAMiss: 1,
  fullSuiteRuns: 6,
  failingClassesCaught: 4,
  failingClassesTotal: 5,
  timeShare: 0.22,
}

describe('RepositoryView', () => {
  it('shows the shadow summary as headline numbers', async () => {
    fakeApi({ '/api/v1/dashboard/repositories/1': { repository: BANK, shadowSummary: [SUMMARY], runs: [RUN], nextBefore: null } })

    renderWithQuery(<RepositoryView id={1} />)

    expect(await screen.findByText('22%')).toBeInTheDocument()
    expect(screen.getByText('1 of 3')).toBeInTheDocument()
    expect(screen.getByText('4 of 5')).toBeInTheDocument()
    expect(screen.getByText('6 needed all tests')).toBeInTheDocument()
  })

  it('lists runs with their outcome in words, not only colour', async () => {
    fakeApi({ '/api/v1/dashboard/repositories/1': { repository: BANK, shadowSummary: [], runs: [RUN], nextBefore: null } })

    renderWithQuery(<RepositoryView id={1} />)

    expect(await screen.findByText('1 of 5 failed')).toBeInTheDocument()
    expect(screen.getByText('cccccc' + 'c')).toBeInTheDocument()
    expect(screen.getByText('1 of 2 classes · caught 1 of 1')).toBeInTheDocument()
    expect(screen.getByText(/No scored runs yet/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Show older runs' })).not.toBeInTheDocument()
  })

  it('offers older runs when there are more', async () => {
    fakeApi({ '/api/v1/dashboard/repositories/1': { repository: BANK, shadowSummary: [], runs: [RUN], nextBefore: 42 } })

    renderWithQuery(<RepositoryView id={1} />)

    expect(await screen.findByRole('button', { name: 'Show older runs' })).toBeInTheDocument()
  })

  it('hides whether a repository the person cannot see exists', async () => {
    fakeApi({})

    renderWithQuery(<RepositoryView id={9} />)

    expect(await screen.findByText(/Not found, or you don’t have access to it on GitHub/)).toBeInTheDocument()
  })
})
