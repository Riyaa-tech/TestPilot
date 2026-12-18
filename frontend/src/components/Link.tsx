import type { MouseEvent, ReactNode } from 'react'
import { navigate } from '../router'

/** A normal link (open in new tab still works) that switches pages without a reload. */
export function Link({ to, className, children }: { to: string; className?: string; children: ReactNode }) {
  function onClick(event: MouseEvent<HTMLAnchorElement>) {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return
    }
    event.preventDefault()
    navigate(to)
  }
  return (
    <a href={to} onClick={onClick} className={className ?? 'text-sky-700 hover:underline'}>
      {children}
    </a>
  )
}
