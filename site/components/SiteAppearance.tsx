'use client'

import { revealAppearance } from '@zerohead/design/appearance'
import { Moon, Sun } from 'lucide-react'
import type { MouseEvent } from 'react'

function toggle(event: MouseEvent<HTMLButtonElement>) {
  const root = document.documentElement
  const next = getComputedStyle(root).colorScheme === 'light' ? 'dark' : 'light'
  revealAppearance(event.currentTarget, () => {
    root.dataset.theme = next
    try {
      localStorage.setItem('zerohead.theme', next)
    } catch {
      // The choice still applies to this page when storage is blocked.
    }
  })
}

export function SiteAppearance() {
  return <button type="button" className="appearance-toggle" title="Light or dark" onClick={toggle}>
    <span className="to-light"><Sun className="i" aria-hidden="true" /><span className="sr-only">Use light theme</span></span>
    <span className="to-dark"><Moon className="i" aria-hidden="true" /><span className="sr-only">Use dark theme</span></span>
  </button>
}
