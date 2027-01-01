'use client'

import type { Mood } from '@zerohead/design/character'
import { BookOpen, Check, ListChecks, Mic, Plus, Sun, Users, X } from 'lucide-react'
import { useId, useState, type ReactNode } from 'react'
import { Character, type Who } from './Character'
import { Ridge } from './Scene'

type Screen = 'Today' | 'Tasks' | 'Team' | 'Library'
type Reply = 'waiting' | 'approved' | 'rejected'

const roles: Record<Who, string> = { Ada: 'Lead', Bo: 'Website', Cy: 'Design', Dee: 'Support' }
const team = Object.keys(roles) as Who[]
const lead: Who = 'Ada'
const places = [['Today', Sun], ['Tasks', ListChecks], ['Team', Users], ['Library', BookOpen]] as const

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

/** One piece of the path: somebody or a mark stands on it, and what it is about is beside it. */
function Step({ on, children }: { on?: ReactNode; children: ReactNode }) {
  return <div className="sample-step"><span className="sample-node">{on}</span><div>{children}</div></div>
}

/** The path itself, which swings a little as it goes on. */
function Trail() {
  const id = useId()
  return <svg className="sample-trail" aria-hidden="true">
    <pattern id={id} width="24" height="168" patternUnits="userSpaceOnUse">
      <path d="M12 0C12 21 20 21 20 42S12 63 12 84S4 105 4 126S12 147 12 168" />
    </pattern>
    <rect width="24" height="100%" fill={`url(#${id})`} />
  </svg>
}

export function HomeSample() {
  const [screen, setScreen] = useState<Screen>('Today')
  const [open, setOpen] = useState<Who>(lead)
  // On a phone a chat has the whole screen.
  const [talking, setTalking] = useState(false)
  const talk = (who: Who) => { setOpen(who); setTalking(true) }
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
  const askReply = <div className="sample-need">
    <h4>Dee asks: Send this reply to Marta?</h4>
    <p className="sample-meta">By email, to marta@example.com</p>
    <p className="paper">Hi Marta, sorry about the bent corner. A new notebook leaves today, and you can keep the first one.</p>
    <div className="acts">
      <button className="btn main small" type="button" onClick={() => setReply('approved')}>Approve</button>
      <button className="btn plain small" type="button" onClick={() => setReply('rejected')}>Reject</button>
    </div>
  </div>
  const askCover = <div className="sample-need">
    <h4>Cy asks: Which cover goes to print?</h4>
    <p className="sample-meta">Fern is green with a leaf, Slate is grey and plain.</p>
    <div className="acts">
      {['Fern', 'Slate'].map(name =>
        <button key={name} className="btn small" type="button" onClick={() => setCover(name)}>{name}</button>)}
    </div>
  </div>
  const face = (who: Who) => <button className="sample-face" type="button" onClick={() => talk(who)}>
    <Character who={who} mood={now[who].mood} /><span className="sr-only">Talk to {who}</span>
  </button>
  /** What is open at the right has its buttons there. */
  const beside = (title: string) => <div className="sample-need is-open"><h4>{title}</h4><p className="sample-meta">Open on the right</p></div>
  const answered = (who?: Who) => <div role="status" className="sample-answered">
    {reply !== 'waiting' && who !== 'Cy' && <p>{reply === 'approved' ? 'You approved it. Dee sent the reply to Marta.' : 'You rejected it. Nothing was sent to Marta.'}</p>}
    {cover && who !== 'Dee' && <p>You answered Cy: {cover}. It goes to print.</p>}
  </div>

  function chat(who: Who) {
    const said: Record<Who, [mine: string, theirs: string]> = {
      Ada: ['The spring notebook goes on sale Friday. Get everything ready.', 'On it. I gave Cy the cover and Bo the order page. I’ll write the newsletter myself.'],
      Bo: ['Is the order page ready?', 'Almost. The button was off the screen on small phones. I fixed it and I’m trying it now.'],
      Cy: ['Can you make a cover for spring?', 'I made two. Fern is green with a leaf, Slate is grey and plain.'],
      Dee: ['Anything new from customers?', 'Marta’s notebook came with a bent corner. I wrote her a reply.'],
    }
    return <section key={who} className="sample-chat" aria-label={`Chat with ${who}`}>
      <header><Character who={who} mood={now[who].mood} /><h3>{who}</h3><small>{roles[who]}. {now[who].doing}</small></header>
      {who !== lead && <button className="sample-close" type="button" onClick={() => setOpen(lead)}><X className="i" aria-hidden="true" /><span className="sr-only">Close</span></button>}
      <div className="bubbles">
        <p className="mine"><span className="sr-only">You: </span>{said[who][0]}</p>
        <p className="theirs"><span className="sr-only">{who}: </span>{said[who][1]}</p>
        {who === lead && <ul className="sample-threads" aria-label="What Ada handed on">
          <li>Cover for spring <small>{now.Cy.needs ? 'Waiting on you' : 'Done'}</small></li>
          <li>Order page <small>Working</small></li>
        </ul>}
        {who === 'Dee' && reply === 'waiting' && askReply}
        {who === 'Cy' && !cover && askCover}
        {(who === 'Dee' || who === 'Cy') && answered(who)}
      </div>
      <p className="sample-box" aria-hidden="true"><Plus className="i" />Message {who}<Mic className="i" /></p>
    </section>
  }

  const person = (who: Who) => <button key={who} type="button" aria-current={open === who || undefined} onClick={() => talk(who)}>
    <Character who={who} mood={now[who].mood} small />
    <span>{who}</span>
    {now[who].needs && <em>1<span className="sr-only"> waits for you</span></em>}
  </button>
  const place = ([name, Icon]: readonly [Screen, typeof Sun]) =>
    <button key={name} type="button" aria-current={screen === name || undefined} onClick={() => { setScreen(name); setOpen(lead); setTalking(false) }}>
      {name === 'Today' && needs > 0 ? <em aria-hidden="true">{needs}</em> : <Icon className="i" aria-hidden="true" />}
      <span>{name}{name === 'Today' && needs > 0 && <span className="sr-only">, {needs} need you</span>}</span>
    </button>
  const row = (who: Who, title: string, says: string, when: string) =>
    <div className="sample-row"><Character who={who} mood={now[who].mood} small /><span><b>{title}</b><small>{says}</small></span><small>{when}</small></div>

  return <div className="sample" data-screen={screen} data-talking={talking || undefined}>
    {screen === 'Today' && <div className="scene land-sky"><Ridge sun={needs > 0} /></div>}
    <p className="sample-company">Fieldnotes</p>
    <div className="sample-main">
      {screen === 'Today' && <>
        <h3 className="sample-day">Thursday</h3>
        <div className="sample-path">
          <Trail />
          <Step on={needs ? <em aria-hidden="true">{needs}</em> : <i className="sample-ring" />}>
            <div className="sample-now">
              <h3>{['Two agents are at work.', 'One thing needs you.', 'Two things need you.'][needs]}</h3>
              <p>{needs ? 'Ada and Bo keep working in the meantime.' : 'Nothing needs you right now.'}</p>
            </div>
          </Step>
          {reply === 'waiting' && <Step on={face('Dee')}>{open === 'Dee' ? beside('Dee asks: Send this reply to Marta?') : askReply}</Step>}
          {!cover && <Step on={face('Cy')}>{open === 'Cy' ? beside('Cy asks: Which cover goes to print?') : askCover}</Step>}
          {needs < 2 && <Step>{answered()}</Step>}
          <Step>
            {row('Ada', 'Newsletter to 1,200 readers', 'Ada is on the second draft', '2 min')}
            {row('Bo', 'Order page for the spring notebook', 'Bo is trying it on a small phone', '4 min')}
          </Step>
          {needs === 0 && <Step><button className="btn small" type="button" onClick={() => { setReply('waiting'); setCover('') }}>Start over</button></Step>}
        </div>
      </>}
      {screen === 'Tasks' && <>
        <h3>Tasks</h3>
        {needs > 0 && <><h4>Needs you</h4><ul>
          {reply === 'waiting' && <Line who="Dee" mood="needs" title="Answer Marta" says="Dee wrote a reply and waits for your yes" />}
          {!cover && <Line who="Cy" mood="needs" title="Cover for the spring notebook" says="Cy made two and waits for your pick" />}
        </ul></>}
        <h4>Working</h4><ul>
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
      {screen === 'Team' && <><h3>Team</h3>
        <ul className="sample-tree" aria-label="Team">
          {team.map(who => <li key={who}><button type="button" aria-current={open === who || undefined} onClick={() => talk(who)}>
            <Character who={who} mood={now[who].mood} small />
            <span><b>{who}</b> <i>{roles[who]}</i><small>{now[who].doing}</small></span>
            {now[who].needs && <em>1<span className="sr-only"> waits for you</span></em>}
          </button></li>)}
        </ul>
      </>}
    </div>
    {chat(open)}
    <div className="sample-dock">
      <div role="group" aria-label="Screens">{places.map(place)}</div>
      <div role="group" aria-label="Your team">{team.map(person)}</div>
      <button className="sample-talk" type="button" aria-current={talking || undefined} onClick={() => talk(lead)}><Character who={lead} mood={now[lead].mood} small /><span>Talk<span className="sr-only"> to {lead}</span></span></button>
    </div>
  </div>
}
