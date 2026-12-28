import { Download } from 'lucide-react'
import { content, installPath } from '../lib/content/load'
import { SiteLink } from './SiteLink'

const words = (text: string) => text.split('**').map((part, index) => index % 2 ? <b key={index}>{part}</b> : part)

// The page holds every system's button. public/system.js names the visitor's system on <html>, and
// main.css then shows that one and puts the others beside it. Without JavaScript all are shown.
export function DownloadApp({ home = false, steps = false }: { home?: boolean; steps?: boolean }) {
  const { app } = content().install
  if (!app) throw new Error('The download buttons need desktop: true in content/installer.yml')
  return <div className="download">
    {app.downloads.map(({ system, needs, guide, files, verify }) => <div key={system} className="download-lead" data-for={system}>
      <div className="download-files">
        {files.map(({ label, short, href }, index) => <a key={href} className={index ? 'btn' : 'btn main'} href={href}
          aria-label={index ? label : undefined}>
          {index === 0 && <Download className="i" aria-hidden="true" />}{index ? short : label}
        </a>)}
      </div>
      <p className="download-needs">{needs}</p>
      {verify && <p>{verify}</p>}
      {home && !steps && <p><SiteLink className="prose-link" href={guide}>{app.help}</SiteLink></p>}
    </div>)}
    <div className="download-lead" data-for="phone">
      {home && !steps && <SiteLink className="btn main" href={installPath}>{app.phoneLink}</SiteLink>}
      <p className="download-needs">{app.phone}</p>
      {home && !steps && <p><a className="prose-link" href="/download/android">{app.phones.android.label}</a>
        {' · '}{app.phones.iphone.name}: {app.phones.iphone.soon}</p>}
    </div>
    <ul className="download-others" aria-label={app.others}>
      {app.downloads.map(({ system, heading, needs, files }) => <li key={system} data-for={system}>
        {files.length === 1 ? <a href={files[0].href}>{files[0].label}</a> : <>
          {heading}: {files.map(({ label, short, href }, index) => <span key={href}>
            {index > 0 && ', '}<a href={href} aria-label={label}>{short}</a>
          </span>)}
        </>}
        <span className="download-needs">{needs}</span>
      </li>)}
    </ul>
    {steps && app.downloads.map(({ system, heading, steps, note }) => <div key={system} className="download-steps" data-for={system}>
      <h3>{heading}: what you will see</h3>
      <ol>{steps.map(step => <li key={step}>{words(step)}</li>)}</ol>
      {note && <p>{words(note)}</p>}
    </div>)}
    {(steps || !home) && <div className="download-phones">
      <h3>{app.phones.heading}</h3>
      <ul>
        <li><b>{app.phones.android.name}</b>{' '}
          <a href="/download/android">{app.phones.android.label}</a> <span className="download-needs">{app.phones.android.needs}</span></li>
        <li><b>{app.phones.iphone.name}</b> <span className="download-needs">{app.phones.iphone.soon}</span></li>
      </ul>
      <p>{app.phones.android.steps}</p>
      <p>{app.phones.text} <SiteLink className="prose-link" href={app.phones.link.to}>{app.phones.link.label}</SiteLink></p>
    </div>}
  </div>
}
