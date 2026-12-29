'use client'

import { usePathname } from 'next/navigation'
import { useEffect, useRef, useState } from 'react'
import { asksNotToBeTracked, onAnswerElsewhere, saveAnswer, savedAnswer, startAnalytics, stopAnalytics } from '../lib/analytics'
import { SiteLink } from './SiteLink'

/** Asks once whether the site may use analytics cookies. The button in the footer asks again. */
export function CookieChoice({ id }: { id: string }) {
  const [open, setOpen] = useState(false)
  const [refused, setRefused] = useState(false)
  const button = useRef<HTMLButtonElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const pressed = useRef(false)
  const owner = usePathname().startsWith('/stats')

  useEffect(() => {
    if (owner) return
    if (asksNotToBeTracked()) {
      stopAnalytics(id)
      setRefused(true)
      return
    }
    const answer = savedAnswer()
    if (answer === 'yes') startAnalytics(id)
    else stopAnalytics(id)
    if (!answer) setOpen(true)
    return onAnswerElsewhere(answer => {
      if (answer === 'yes') startAnalytics(id)
      else stopAnalytics(id)
      setOpen(!answer)
    })
  }, [id, owner])

  // Only a question the visitor asked for takes the focus.
  useEffect(() => { if (open && pressed.current) heading.current?.focus() }, [open])

  function close() {
    setOpen(false)
    if (pressed.current) button.current?.focus()
    pressed.current = false
  }
  function choose(answer: 'yes' | 'no') {
    saveAnswer(answer)
    if (answer === 'yes') startAnalytics(id)
    else stopAnalytics(id)
    close()
  }

  if (owner) return null
  return <>
    <button ref={button} type="button" className="cookie-open" onClick={() => { pressed.current = true; setOpen(true); heading.current?.focus() }}>Cookie settings</button>
    {open && <section className="cookies" aria-labelledby="cookies-title">
      <h2 id="cookies-title" ref={heading} tabIndex={-1}>{refused ? 'Analytics is off' : 'May we use analytics cookies?'}</h2>
      {refused ? <p>Your browser asks sites not to track you, so this one does not.</p>
        : <p>They show us how people find zerohead and what they do on this site. <SiteLink href="/privacy#analytics-cookies">What Google gets</SiteLink></p>}
      <div className="acts">
        {refused ? <button type="button" className="btn" onClick={close}>Close</button> : <>
          <button type="button" className="btn" onClick={() => choose('no')}>No thanks</button>
          <button type="button" className="btn" onClick={() => choose('yes')}>Allow</button>
        </>}
      </div>
    </section>}
  </>
}
