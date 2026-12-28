'use client'

import { useEffect } from 'react'
import { sendEvent } from '../lib/analytics'
import { countPress } from '../lib/count'

/** Counts presses on links to the install page and to GitHub, and tells analytics about downloads, wherever they are on the site. */
export function PressCounter({ install, repoUrl }: { install: string; repoUrl: string }) {
  useEffect(() => {
    const pressed = (event: MouseEvent) => {
      const link = event.target instanceof Element ? event.target.closest('a') : null
      if (!link) return
      const file = link.origin === location.origin && /^\/download\/(?:desktop\/)?([a-z-]+)$/.exec(link.pathname)?.[1]
      if (file) sendEvent('app_download', { file })
      else if (link.classList.contains('btn') && link.pathname === install) countPress('get_started')
      else if (repoUrl && link.href.startsWith(repoUrl)) countPress('github')
    }
    document.addEventListener('click', pressed)
    return () => document.removeEventListener('click', pressed)
  }, [install, repoUrl])
  return null
}
