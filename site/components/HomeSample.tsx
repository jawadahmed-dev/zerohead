'use client'

import type { Mood } from '@zerohead/design/character'
import { BookOpen, Check, ListChecks, Sun, Users } from 'lucide-react'
import { useState, type ReactNode } from 'react'
import { Character, type Who } from './Character'
import { Cast, Ridge, type Actor } from './Scene'

type Screen = 'Today' | 'Tasks' | 'Library' | 'Team' | Who
type Reply = 'waiting' | 'approved' | 'rejected'

const roles: Record<Who, string> = { Ada: 'Lead', Bo: 'Website', Cy: 'Design', Dee: 'Support' }
const team = Object.keys(roles) as Who[]
const places = [['Today', Sun], ['Tasks', ListChecks], ['Library', BookOpen]] as const
const tabs = [['Today', Sun], ['Team', Users], ['Tasks', ListChecks], ['Library', BookOpen]] as const

const pages: [title: string, says: string, who: Who, when: string][] = [
  ['How we talk to customers', 'Short, warm, no jargon.', 'Ada', '1 hour ago'],
  ['Prices of 12 other shops', 'Most sell a notebook at $14 to $18.', 'Bo', '3 hours ago'],
  ['What to do with returns', 'Send a new one first, then ask.', 'Dee', 'yesterday'],
  ['Spring notebook, the plan', 'On sale Friday. Newsletter the day before.', 'Ada', '2 days ago'],
]

function Line({ who, mood, title, says, end }: { who: Who; mood: Mood; title: string; says: string; end?: ReactNode }) {
  return <li className="sample-line">
    <Character who={who} mood={mood} small />
    <span><b>{title}</b><small>{says}</small></span>
    {end}
  </li>
}

export function HomeSample() {
  const [screen, setScreen] = useState<Screen>('Today')
  const [reply, setReply] = useState<Reply>('waiting')
  const [cover, setCover] = useState('')
  const needs = Number(reply === 'waiting') + Number(!cover)

  const now: Record<Who, { mood: Mood; doing: string; needs?: boolean }> = {
    Ada: { mood: 'write', doing: 'Writing the newsletter' },
    Bo: { mood: 'build', doing: 'Fixing the order page' },
    Cy: cover ? { mood: 'done', doing: `Finished the ${cover} cover` } : { mood: 'needs', doing: 'Waiting on you', needs: true },
    Dee: reply === 'waiting' ? { mood: 'needs', doing: 'Waiting on you', needs: true }
      : reply === 'approved' ? { mood: 'done', doing: 'Sent the reply' } : { mood: 'idle', doing: 'Did not send it' },
  }
  const cast: Actor[] = [...team].sort((a, b) => Number(now[b].needs ?? false) - Number(now[a].needs ?? false))
    .map(who => [who, now[who].mood, now[who].doing])

  const askReply = <div className="sample-need">
    <h4>Dee asks: Send this reply to Marta?</h4>
    <p className="sample-meta">By email, to marta@example.com</p>
    <p className="paper">Hi Marta, sorry about the bent corner. A new notebook leaves today, and you can keep the first one.</p>
    <div className="acts">
      <button className="btn main small" type="button" onClick={() => setReply('approved')}>Approve</button>
      <button className="btn plain small" type="button" onClick={() => setReply('rejected')}>Reject</button>
    </div>
  </div>
  const askCover = <div className="sample-ask">
    <Character who="Cy" mood="needs" small />
    <span><b>Which cover goes to print?</b><small>Cy made two for the spring notebook.</small></span>
    <span className="sample-choices">
      {['Fern', 'Slate'].map(name =>
        <button key={name} className="btn small" type="button" onClick={() => setCover(name)}>{name}</button>)}
    </span>
  </div>
  const answered = <div role="status" className="sample-answered">
    {reply !== 'waiting' && <p>{reply === 'approved' ? 'You approved it. Dee sent the reply to Marta.' : 'You rejected it. Nothing was sent to Marta.'}</p>}
    {cover && <p>You answered Cy: {cover}. It goes to print.</p>}
  </div>

  function chat(who: Who) {
    const said: Record<Who, [mine: string, theirs: string]> = {
      Ada: ['The spring notebook goes on sale Friday. Get everything ready.', 'On it. I gave Cy the cover and Bo the order page. I’ll write the newsletter myself.'],
      Bo: ['Is the order page ready?', 'Almost. The button was off the screen on small phones. I fixed it and I’m trying it now.'],
      Cy: ['Can you make a cover for spring?', 'I made two. Fern is green with a leaf, Slate is grey and plain.'],
      Dee: ['Anything new from customers?', 'Marta’s notebook came with a bent corner. I wrote her a reply.'],
    }
    return <>
      <header className="sample-chat-head"><Character who={who} mood={now[who].mood} /><span><h3>{who} <i>{roles[who]}</i></h3><small>{now[who].doing}</small></span></header>
      <div className="bubbles">
        <p className="mine"><span className="sr-only">You: </span>{said[who][0]}</p>
        <p className="theirs"><span className="sr-only">{who}: </span>{said[who][1]}</p>
        {who === 'Dee' && reply === 'waiting' && askReply}
        {who === 'Cy' && !cover && askCover}
        {(who === 'Dee' || who === 'Cy') && answered}
      </div>
    </>
  }

  const teamList = <ul className="sample-team" aria-label="Team">
    {team.map(who => <li key={who}>
      <button type="button" aria-current={screen === who || undefined} onClick={() => setScreen(who)}>
        <Character who={who} mood={now[who].mood} small />
        <span><b>{who}</b> <i>{roles[who]}</i><small>{now[who].doing}</small></span>
        {now[who].needs && <em>1<span className="sr-only"> waits for you</span></em>}
      </button>
    </li>)}
  </ul>
  const place = ([name, Icon]: readonly [Screen, typeof Sun]) =>
    <button key={name} type="button" aria-current={screen === name || undefined} onClick={() => setScreen(name)}>
      <Icon className="i" aria-hidden="true" />{name}
      {name === 'Today' && needs > 0 && <em>{needs}<span className="sr-only"> need you</span></em>}
    </button>

  return <div className="sample">
    <div className="sample-side">
      <p className="sample-company">Fieldnotes</p>
      <div className="sample-places" role="group" aria-label="Screens">{places.map(place)}</div>
      <p className="sample-group">Team</p>
      {teamList}
      <div className="sample-spent"><p>Spent this month <b>$41.80 of $120</b></p><div className="meter"><i className="w-[35%]" /></div></div>
    </div>
    <div className="sample-main">
      {screen === 'Today' && <>
        <div className="scene land-sky">
          <Ridge sun={needs > 0} />
          <h3>{['Two agents are at work.', 'One thing needs you.', 'Two things need you.'][needs]}</h3>
          <p>{needs ? 'Ada and Bo keep working in the meantime.' : 'Nothing needs you right now.'}</p>
          <Cast actors={cast} label="The sample team now" />
        </div>
        {reply === 'waiting' && askReply}
        {!cover && askCover}
        {answered}
        {needs === 0 && <button className="btn small sample-again" type="button" onClick={() => { setReply('waiting'); setCover('') }}>Start over</button>}
      </>}
      {screen === 'Tasks' && <>
        <h3>Tasks</h3>
        {needs > 0 && <><h4>Needs you</h4><ul>
          {reply === 'waiting' && <Line who="Dee" mood="needs" title="Answer Marta" says="Dee wrote a reply and waits for your yes" />}
          {!cover && <Line who="Cy" mood="needs" title="Cover for the spring notebook" says="Cy made two and waits for your pick" />}
        </ul></>}
        <h4>Working now</h4><ul>
          <Line who="Ada" mood="write" title="Newsletter to 1,200 readers" says="Ada is on the second draft" end={<small>2 min</small>} />
          <Line who="Bo" mood="build" title="Order page for the spring notebook" says="Bo is trying it on a small phone" end={<small>4 min</small>} />
        </ul>
        <h4>Finished</h4><ul>
          {reply === 'approved' && <Line who="Dee" mood="done" title="Answer Marta" says="Dee sent the reply" end={<Check className="i" aria-hidden="true" />} />}
          {cover && <Line who="Cy" mood="done" title="Cover for the spring notebook" says={`You picked ${cover}`} end={<Check className="i" aria-hidden="true" />} />}
          <Line who="Bo" mood="idle" title="Prices of 12 other shops" says="Bo wrote a page for the Library" end={<Check className="i" aria-hidden="true" />} />
        </ul>
      </>}
      {screen === 'Library' && <>
        <h3>Library</h3>
        <ul className="sample-pages">{pages.map(([title, says, who, when]) => <li key={title}>
          <h4>{title}</h4><p>{says}</p><small><Character who={who} small />{who}, {when}</small>
        </li>)}</ul>
      </>}
      {screen === 'Team' && <><h3>Team</h3>{teamList}</>}
      {(team as string[]).includes(screen) && chat(screen as Who)}
    </div>
    <div className="sample-tabs" role="group" aria-label="Screens on a phone">{tabs.map(place)}</div>
  </div>
}
