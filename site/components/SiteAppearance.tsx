'use client'

import { revealAppearance } from '@zerohead/design/appearance'
import { Flame, Moon, Printer, Sun } from 'lucide-react'
import type { MouseEvent } from 'react'

function keep(key: string, value: string) {
  try {
    localStorage.setItem(key, value)
  } catch {
    // The choice still applies to this page when storage is blocked.
  }
}

function otherTheme(event: MouseEvent<HTMLButtonElement>) {
  const root = document.documentElement
  const next = getComputedStyle(root).colorScheme === 'light' ? 'dark' : 'light'
  revealAppearance(event.currentTarget, () => {
    root.dataset.theme = next
    keep('zerohead.theme', next)
  })
}

function otherLook(event: MouseEvent<HTMLButtonElement>) {
  const root = document.documentElement
  const next = root.dataset.design === 'photocopy' ? 'ashfall' : 'photocopy'
  revealAppearance(event.currentTarget, () => {
    if (next === 'photocopy') root.dataset.design = next
    else delete root.dataset.design
    keep('zerohead.design', next)
  })
}

/** The two looks of the app, and light or dark. CSS shows the one that is not on. */
export function SiteAppearance() {
  return <>
    <button type="button" className="appearance-toggle" title="Ashfall or Photocopy" onClick={otherLook}>
      <span className="to-photocopy"><Printer className="i" aria-hidden="true" /><span className="sr-only">Use the Photocopy look</span></span>
      <span className="to-ashfall"><Flame className="i" aria-hidden="true" /><span className="sr-only">Use the Ashfall look</span></span>
    </button>
    <button type="button" className="appearance-toggle" title="Light or dark" onClick={otherTheme}>
      <span className="to-light"><Sun className="i" aria-hidden="true" /><span className="sr-only">Use light theme</span></span>
      <span className="to-dark"><Moon className="i" aria-hidden="true" /><span className="sr-only">Use dark theme</span></span>
    </button>
  </>
}
