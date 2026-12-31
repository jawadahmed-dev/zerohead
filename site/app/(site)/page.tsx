import { ArrowRight, ChevronDown, ChevronRight } from 'lucide-react'
import type { ReactNode } from 'react'
import { HomeSample } from '../../components/HomeSample'
import { LibraryPicture, limitPictures, PhonePicture, TeamPicture, WeekPicture } from '../../components/HomePictures'
import { DownloadApp } from '../../components/DownloadApp'
import { DownloadCount } from '../../components/DownloadCount'
import { InstallCommands } from '../../components/InstallCommands'
import { JsonLd, SocialMetadata } from '../../components/PageMetadata'
import { Cast, Ridge } from '../../components/Scene'
import { SiteLink } from '../../components/SiteLink'
import { content } from '../../lib/content/load'
import type { ChapterId } from '../../lib/content/schema'
import { faqItems, homeGraph, metadataFor } from '../../lib/seo'

const adapters = [
  ['Claude Code', 'claude-code'], ['Codex', 'codex'], ['Antigravity', 'antigravity'],
  ['OpenCode', 'opencode'], ['Cursor', 'cursor'], ['Pi', 'pi'],
]

export function generateMetadata() {
  const { home, source } = content()
  return metadataFor('/', home.title, source.description)
}

export default function Home() {
  const { home, install, installer, source, version, repoUrl } = content()
  const { start, app } = install
  const systems = installer.macos_windows ? 'Linux, Mac and Windows.' : 'Linux.'

  function chapter(id: ChapterId, picture: ReactNode, look: 'left' | 'right' | 'full') {
    const { headline, copy, more, link } = home.chapters.find(chapter => chapter.id === id)!
    return <section id={id} className={`chapter chapter-${look}`}>
      <div className="inner">
        <div className="chapter-copy">
          <h2>{headline}</h2>
          {copy && <p>{copy}</p>}
          {more && <p>{more}</p>}
          <p><SiteLink className="more-link" href={link.to}>{link.label}</SiteLink></p>
        </div>
        {picture}
      </div>
    </section>
  }

  return <>
    <SocialMetadata path="/" title={home.title} description={source.description} />
    <JsonLd value={homeGraph()} />
    <main id="main">
      <section className="hero land-sky">
        <Ridge sun />
        <div className="inner">
          <h1>{home.headline}</h1>
          <p className="lede">{home.lede}</p>
          <div className="acts">
            {app ? <DownloadApp home /> : <SiteLink className="btn main" href={home.primary.to}>
              {installer.ready ? home.installGuide.label : home.primary.label}
            </SiteLink>}
            <a className="more-link" href={home.explore.to}>{home.explore.label}</a>
          </div>
          {app ? null : installer.ready
            ? <p className="hero-note">{repoUrl ? 'Free and open source. ' : ''}{systems}</p>
            : <p className="hero-note"><b>{source.status.lead}</b> {source.status.text} {install.status}</p>}
        </div>
        <div className="inner">
          <Cast label="A sample team" actors={[
            ['Ada', 'write', 'Writing the newsletter'], ['Cy', 'needs', 'Waiting on you'],
            ['Bo', 'build', 'Fixing the order page'], ['Dee', 'read', 'Reading new reviews'],
          ]} />
        </div>
      </section>
      <nav className="platforms" aria-label="Supported agents">
        <div className="inner">
          <span>Works with</span>
          {adapters.map(([name, slug]) => <SiteLink key={slug} href={`/docs/agents/${slug}`}>{name}</SiteLink>)}
        </div>
      </nav>
      <section id="stage" className="stage inner" aria-labelledby="stage-title">
        <h2 id="stage-title">{home.stage.headline}</h2>
        <p className="under-title">{home.stage.copy}</p>
        <HomeSample />
      </section>
      {chapter('setup', <ol className="limits">
        {home.setup.map((step, index) => <li key={step.title} className="card">
          <h3>{index + 1}. {step.title}</h3><p>{step.copy}</p>
        </li>)}
      </ol>, 'full')}
      {chapter('teams', <TeamPicture />, 'left')}
      {chapter('week', <WeekPicture />, 'full')}
      {chapter('limits', <ul className="limits">
        {home.limits.map((limit, index) => <li key={limit.title} className="card">
          <h3>{limit.title}</h3><p>{limit.copy}</p>{limitPictures[index]}
        </li>)}
      </ul>, 'full')}
      {chapter('library', <LibraryPicture />, 'right')}
      {chapter('away', <PhonePicture />, 'left')}
      <section id="faq" className="faq inner">
        <h2>{home.faq.title}</h2>
        <div>
          {faqItems().map(item => <details key={item.question}>
            <summary>{item.question}<ChevronDown className="i" aria-hidden="true" /></summary>
            <p>{item.answer}</p>
          </details>)}
        </div>
      </section>
      <section className="closing land-sky">
        <Ridge />
        <div className="inner">
          <h2>{home.closing.headline}</h2>
          <p className="under-title">{app?.closing ?? home.closing.subcopy}</p>
          {installer.ready ? <>
            {app ? <>
              <DownloadApp home steps />
              <p className="status trust-strip">
                {source.trustSource}{repoUrl && <> (<a className="prose-link" href={repoUrl}>source on GitHub</a>)</>}
                {!source.trustSource.endsWith('.') && '.'}<DownloadCount />
              </p>
              <details className="other-systems">
                <summary><ChevronRight className="i" aria-hidden="true" />{app.more}</summary>
                <h3>{app.terminal}</h3>
                <p className="more">{app.terminalText}</p>
                <InstallCommands start={start} trustSource={source.trustSource} repoUrl={repoUrl} count={false} />
              </details>
              <div className="get-started">
                <h3>{app.started.heading}</h3>
                <ol>{app.started.steps.map(step => <li key={step}>{step}</li>)}</ol>
              </div>
            </> : <InstallCommands start={start} trustSource={source.trustSource} repoUrl={repoUrl} />}
            <div className="acts">
              <SiteLink className={app ? 'btn' : 'btn main'} href={app?.started.link.to ?? home.closing.primary.to}>
                {app?.started.link.label ?? home.closing.primary.label}<ArrowRight className="i" aria-hidden="true" />
              </SiteLink>
              <SiteLink className="more-link" href={home.closing.secondary.to}>{home.closing.secondary.label}</SiteLink>
            </div>
          </> : <>
            <p className="more">{start.text} <SiteLink href={start.link.to}>{start.link.label}</SiteLink></p>
            {start.note && <p className="more">{start.note}</p>}
          </>}
        </div>
      </section>
      <nav className="guides" aria-label="Guides and news">
        <div className="inner">
          {[['Use cases', home.guides.useCases], ['Compare', home.guides.comparisons]].map(([title, links]) =>
            <div key={title as string}>
              <h2>{title as string}</h2>
              <ul>{(links as typeof home.guides.useCases).map(link =>
                <li key={link.to}><SiteLink href={link.to}>{link.label}</SiteLink></li>)}</ul>
            </div>)}
          <div>
            <h2>News</h2>
            <ul><li><SiteLink href="/changelog">What changed in {version}</SiteLink></li></ul>
          </div>
        </div>
      </nav>
    </main>
  </>
}
