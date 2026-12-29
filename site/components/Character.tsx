'use client'

import { play, type BotLook, type Mood } from '@zerohead/design/character'
import { useEffect, useRef } from 'react'

/** The sample company's team. */
export const looks = {
  Ada: { shape: 'bunny', color: 'honey' },
  Bo: { shape: 'bear', color: 'coral' },
  Cy: { shape: 'cat', color: 'sky' },
  Dee: { shape: 'cloud', color: 'moss' },
} satisfies Record<string, BotLook>
export type Who = keyof typeof looks

/** What it does always stands in words beside it, so screen readers skip it. */
export function Character({ who, mood = 'idle', small = false }: { who: Who; mood?: Mood; small?: boolean }) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const playing = useRef<ReturnType<typeof play>>(undefined)
  useEffect(() => {
    playing.current = play(canvas.current!, { look: looks[who], mood, small })
    return playing.current.stop
    // The next effect keeps it in step.
  }, [who]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => playing.current?.change({ look: looks[who], mood, small }), [who, mood, small])
  return <canvas ref={canvas} className="character" data-mood={mood} aria-hidden="true" />
}
