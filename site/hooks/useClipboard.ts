'use client'

import { useEffect, useRef, useState } from 'react'

export function useClipboard(onCopied?: (text: string) => void) {
  const [copied, setCopied] = useState<string | null>(null)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  useEffect(() => () => clearTimeout(timer.current), [])

  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text)
      setCopied(text)
      onCopied?.(text)
      clearTimeout(timer.current)
      timer.current = setTimeout(() => setCopied(null), 2000)
    } catch {
      // The browser may deny clipboard access.
    }
  }

  return { copied, copy }
}
