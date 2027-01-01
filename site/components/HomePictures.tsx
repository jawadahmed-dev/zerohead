import type { Mood } from '@zerohead/design/character'
import { ArrowUp, BookOpen, Check, ListChecks, Lock, Users } from 'lucide-react'
import type { ReactNode } from 'react'
import { Character, type Who } from './Character'
import { Ridge } from './Scene'

/** A picture of the app. Its buttons do nothing, so it is described once and hidden otherwise. */
function Picture({ says, className, children }: { says: string; className: string; children: ReactNode }) {
  return <figure className={'picture ' + className}>
    <div aria-hidden="true">{children}</div>
    <figcaption className="sr-only">{says}</figcaption>
  </figure>
}

const parts: [Who, Mood, string, string][] = [
  ['Cy', 'done', 'Two covers to choose from', 'Finished in 12 min'],
  ['Bo', 'build', 'Order page for the spring notebook', 'Working, 4 min'],
  ['Ada', 'write', 'Newsletter to 1,200 readers', 'Working, 2 min'],
]

export function TeamPicture() {
  return <Picture className="picture-chat" says="You ask Ada to get the spring notebook ready. Ada gives Cy the cover and Bo the order page, writes the newsletter herself, and one card shows that one of three parts is done.">
    <p className="mine">The spring notebook goes on sale Friday. Get everything ready.</p>
    <div className="bubble-row"><Character who="Ada" small /><p className="theirs">On it. I gave Cy the cover and Bo the order page. I’ll write the newsletter myself.</p></div>
    <div className="card">
      <p className="card-title">Ada is on 3 things <small>1 of 3 done</small></p>
      <div className="meter"><i className="w-1/3" /></div>
      <ul>{parts.map(([who, mood, title, state]) => <li key={who} className="sample-line">
        <Character who={who} mood={mood} small />
        <span><b>{title}</b><small>{who}. {state}</small></span>
        {mood === 'done' ? <Check className="i" /> : <i className="working-dot" />}
      </li>)}</ul>
    </div>
    <p className="message-box">Message Ada <span><ArrowUp className="i" /></span></p>
  </Picture>
}

const week: [day: string, Who, Mood, time: string, what: string][] = [
  ['Mon', 'Ada', 'write', '09:00', 'Plan the week'],
  ['Tue', 'Dee', 'read', '08:30', 'Answer reviews'],
  ['Wed', 'Bo', 'search', '10:00', 'Check the shop'],
  ['Thu', 'Dee', 'read', '08:30', 'Answer reviews'],
  ['Fri', 'Cy', 'build', '14:00', 'Photos for next week'],
]

export function WeekPicture() {
  return <ul className="week-days" aria-label="A sample week">
    {week.map(([day, who, mood, time, what]) => <li key={day}>
      <b className="week-day">{day}</b>
      <Character who={who} mood={mood} />
      <small>{time}<span className="sr-only">, {who}</span></small>
      <b>{what}</b>
    </li>)}
  </ul>
}

const spent = [['Ada', '$18.40 of $45', 'w-[41%]'], ['Bo', '$12.60 of $35', 'w-[36%]'], ['Dee', '$14.70 of $15', 'w-[98%]']]

export const limitPictures = [
  <Picture key="words" className="" says="A request to approve shows the whole email to Marta.">
    <p className="paper"><small>To marta@example.com</small>Hi Marta, sorry about the bent corner.</p>
  </Picture>,
  <Picture key="spent" className="picture-spent" says="Ada, Bo and Dee each have a monthly limit and show how much of it is spent. Dee has almost reached hers, so her next run waits.">
    {spent.map(([who, amount, width]) => <div key={who}><p>{who} <b>{amount}</b></p><div className="meter"><i className={width} /></div></div>)}
    <div><p>Held, budget used up</p></div>
  </Picture>,
  <Picture key="failed" className="" says="Bo could not open the order page, and you can let him try again.">
    <div className="sample-line"><Character who="Bo" mood="failed" small /><span><b>Order page</b><small>The site did not open.</small></span><span className="btn small">Try again</span></div>
  </Picture>,
]

const library: [title: string, says: string, who: Who, when: string][] = [
  ['How we talk to customers', 'Short, warm, no jargon.', 'Ada', '1 hour ago'],
  ['Prices of 12 other shops', 'Most sell at $14 to $18.', 'Bo', '3 hours ago'],
  ['Fern cover', '', 'Cy', 'today'],
  ['What to do with returns', 'Send a new one first.', 'Dee', 'yesterday'],
]

export function LibraryPicture() {
  return <Picture className="picture-library" says="A library with pages about customers, prices and returns, and the picture of a cover, each with who made it.">
    {library.map(([title, says, who, when]) => <div key={title} className="card">
      {!says && <div className="cover"><span className="ridge-art land-art" /></div>}
      <p className="card-title">{title}</p>
      {says && <p>{says}</p>}
      <small><Character who={who} small />{who}, {when}</small>
    </div>)}
  </Picture>
}

export function PhonePicture() {
  return <Picture className="picture-phone" says="On a phone, Today says that one thing needs you, and shows the reply Dee wants to send with a button to approve it.">
    <div className="phone-screen">
      <div className="scene land-sky"><Ridge sun /></div>
      <p className="phone-day">Thursday</p>
      <div className="phone-step"><i className="phone-sun">1</i><p className="scene-title">One thing needs you.</p></div>
      <div className="phone-step">
        <Character who="Dee" mood="needs" />
        <div className="card">
          <p className="card-title">Send this reply to Marta?</p>
          <p className="paper">Hi Marta, sorry about the bent corner. A new notebook leaves today.</p>
          <span className="btn main">Approve</span>
        </div>
      </div>
      <div className="phone-step"><Character who="Ada" mood="write" /><p><b>Newsletter</b><small>Ada is writing, 2 min</small></p></div>
      <div className="phone-bar">
        <span><i className="phone-sun">1</i>Today</span><span><ListChecks className="i" />Tasks</span>
        <span><Character who="Ada" small />Talk</span>
        <span><Users className="i" />Team</span><span><BookOpen className="i" />Library</span>
      </div>
    </div>
    <p className="phone-note"><Lock className="i" />Encrypted from your phone to your computer</p>
  </Picture>
}
