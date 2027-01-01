import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Project } from '../types'
import { CopyButton } from './CopyButton'
import { TokenNotice } from './TokenNotice'

afterEach(() => vi.restoreAllMocks())

describe('CopyButton', () => {
  it('copies with one click and confirms it', async () => {
    const user = userEvent.setup()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue()
    render(<CopyButton text="tp_secret123" label="Copy token" />)
    await user.click(screen.getByRole('button', { name: 'Copy token' }))
    expect(writeText).toHaveBeenCalledWith('tp_secret123')
    expect(screen.getByRole('button', { name: 'Copied' })).toHaveTextContent('Copied')
    expect(screen.getByRole('status')).toHaveTextContent('Copied to the clipboard.')
  })

  it('says so when copying fails', async () => {
    const user = userEvent.setup()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'))
    render(<CopyButton text="x" />)
    await user.click(screen.getByRole('button', { name: 'Copy' }))
    expect(screen.getByRole('status')).toHaveTextContent('Could not copy')
  })
})

describe('TokenNotice', () => {
  it('shows the token with a copy button beside it', async () => {
    const user = userEvent.setup()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue()
    const project = { id: 3, name: 'Shop', token: 'tp_abc' } as Project
    render(<TokenNotice project={project} onClose={() => {}} />)
    expect(screen.getByLabelText('Project token')).toHaveValue('tp_abc')
    await user.click(screen.getByRole('button', { name: 'Copy token' }))
    expect(writeText).toHaveBeenCalledWith('tp_abc')
  })
})
