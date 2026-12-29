import { screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BANK, RUN, fakeApi, renderWithQuery } from '../test/fakeApi'
import { RunView } from './RunView'

afterEach(() => vi.unstubAllGlobals())

const DETAIL = {
  repository: BANK,
  run: RUN,
  reasonText: 'TestPilot is learning this repository.',
  analysis: {
    status: 'DONE',
    baseSha: 'b'.repeat(40),
    fullSuiteReasons: [],
    categories: ['METHOD_BODY'],
    filesChanged: 1,
    impactedTests: ['com.bank.InterestTest'],
    testClassesFound: 2,
    analysisMs: 30,
    error: null,
  },
  shadow: [
    { score: RUN.shadow[0], selectedTests: ['com.bank.InterestTest'], missedTests: [] },
    {
      score: { ...RUN.shadow[0], selector: 'B2_B3_history', caught: 0 },
      selectedTests: ['com.bank.AccountTest'],
      missedTests: ['com.bank.InterestTest'],
    },
  ],
  classes: [
    { className: 'com.bank.InterestTest', outcome: 'FAILED', tests: 3, failedTests: 1, durationMs: 840 },
    { className: 'com.bank.AccountTest', outcome: 'PASSED', tests: 2, failedTests: 0, durationMs: 160 },
  ],
}

describe('RunView', () => {
  it('explains the change, the shadow guesses and the real outcome', async () => {
    fakeApi({ '/api/v1/dashboard/runs/42': DETAIL })

    renderWithQuery(<RunView id={42} />)

    expect(await screen.findByText(/1 files changed, 2 test classes found/)).toBeInTheDocument()
    expect(screen.getByText('method body')).toBeInTheDocument()
    expect(screen.getByText('None')).toBeInTheDocument()
    expect(screen.getByText('1 missed')).toBeInTheDocument()
    expect(screen.getByText('Failed (1)')).toBeInTheDocument()
    expect(screen.getByText('Passed')).toBeInTheDocument()
  })

  it('shows policy P as a shadow-only prototype with each test risk and reasons', async () => {
    fakeApi({
      '/api/v1/dashboard/runs/42': {
        ...DETAIL,
        shadow: [
          ...DETAIL.shadow,
          {
            score: { ...RUN.shadow[0], selector: 'P_shadow' },
            selectedTests: ['com.bank.InterestTest'],
            missedTests: [],
            model: {
              modelVersion: 'p-tcpci-v1',
              decision: 'SELECTIVE',
              reason: 'risk budget',
              testsScored: 2,
              tests: [
                { test: 'com.bank.InterestTest', probability: 0.4, selected: true, reasons: ['reaches changed code (distance 1)'] },
                { test: 'com.bank.AccountTest', probability: 0.0004, selected: false, reasons: ['no earlier runs recorded'] },
              ],
            },
          },
        ],
      },
    })

    renderWithQuery(<RunView id={42} />)

    expect(await screen.findByText('Policy P: estimated failure risk (shadow mode)')).toBeInTheDocument()
    expect(screen.getByText(/never chooses which tests run/)).toBeInTheDocument()
    expect(screen.getByText('40%')).toBeInTheDocument()
    expect(screen.getByText('<0.1%')).toBeInTheDocument()
    expect(screen.getByText('reaches changed code (distance 1)')).toBeInTheDocument()
    expect(screen.getByText('Policy P (trained model, research prototype)')).toBeInTheDocument()
  })

  it('names the safety rule when only the full suite is safe', async () => {
    fakeApi({
      '/api/v1/dashboard/runs/42': {
        ...DETAIL,
        analysis: { ...DETAIL.analysis, fullSuiteReasons: ['build file changed: pom.xml'] },
      },
    })

    renderWithQuery(<RunView id={42} />)

    expect(await screen.findByText('build file changed: pom.xml')).toBeInTheDocument()
  })
})
