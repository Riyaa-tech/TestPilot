import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import type { Update } from '../types'
import { SelectionRecord } from './SelectionRecord'

const update: Update = {
  id: 7,
  beforeSha: 'a'.repeat(40),
  afterSha: 'b'.repeat(40),
  branch: 'main',
  pushedAt: '2026-12-31T10:00:00Z',
  receivedAt: '2026-12-31T10:00:05Z',
  author: 'Asha Rao',
  message: 'Change tax',
  commits: [],
  changedFiles: [],
  changedClasses: [],
  blame: [],
  results: { classes: 2, tests: 5, failed: 0, timeMs: 300 },
  selection: {
    mode: 'EXPANDED',
    reason: 'Selected 2 of 5 tests.',
    totalTests: 5,
    selectedCount: 2,
    modelVersion: 'tp-gbm-1',
    durationMs: 42,
    tests: [
      { testClass: 'shop.TaxRulesTest', path: 'src/test/java/shop/TaxRulesTest.java', confidence: 0.93,
        reason: 'Calls TaxRules.taxOn, which changed.', source: 'MODEL' },
      { testClass: 'shop.CheckoutTest', path: 'src/test/java/shop/CheckoutTest.java', confidence: 0.21,
        reason: 'Model confidence low (0.21); added by dependency analysis.', source: 'DEPENDENCY' },
    ],
  },
}

describe('SelectionRecord', () => {
  it('shows selected versus total, and the tests with reason and confidence in a dropdown', async () => {
    render(<SelectionRecord update={update} testUrl={(p) => `https://github.com/o/r/blob/${update.afterSha}/${p}`} />)
    expect(screen.getByText('2 of 5 tests selected')).toBeInTheDocument()
    expect(screen.getByText('Expanded')).toBeInTheDocument()
    expect(screen.getByText('5 tests ran, 0 failed')).toBeInTheDocument()
    expect(screen.queryByText('TaxRulesTest')).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /show selected tests/i }))
    const link = screen.getByRole('link', { name: 'TaxRulesTest' })
    expect(link).toHaveAttribute('href', `https://github.com/o/r/blob/${'b'.repeat(40)}/src/test/java/shop/TaxRulesTest.java`)
    expect(screen.getByText('Calls TaxRules.taxOn, which changed.')).toBeInTheDocument()
    expect(screen.getByText('93%')).toBeInTheDocument()
    expect(screen.getByText('21%')).toBeInTheDocument()
    expect(screen.getByText('Dependency analysis')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: 'Confidence 93%' })).toHaveAttribute('aria-valuenow', '93')
  })
})
