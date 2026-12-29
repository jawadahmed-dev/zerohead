import type { Mood } from '@zerohead/design/character'
import { Character, type Who } from './Character'

export type Actor = [who: Who, mood: Mood, doing: string]

/** The ridge. The sun is up only where somebody waits for an answer, and words beside it say so. */
export function Ridge({ sun = false }: { sun?: boolean }) {
  return <div className="ridge" aria-hidden="true">
    <span className="ridge-sun land-sun" data-up={sun || undefined} />
    <span className="ridge-art land-art" />
    <span className="ridge-art ridge-left land-art" />
  </div>
}

export function Cast({ actors, label }: { actors: Actor[]; label: string }) {
  return <ul className="cast" aria-label={label}>
    {actors.map(([who, mood, doing]) => <li key={who}>
      <Character who={who} mood={mood} />
      <b>{who}</b>
      <small>{doing}</small>
    </li>)}
  </ul>
}
