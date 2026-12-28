import type { ReactNode } from 'react'
import { PressCounter } from '../../components/PressCounter'
import { SiteBar } from '../../components/SiteBar'
import { SiteFooter } from '../../components/SiteFooter'
import { content } from '../../lib/content/load'

export default function SiteLayout({ children }: { children: ReactNode }) {
  const { groups, repoUrl, analyticsId } = content()
  return <>
    <PressCounter install="/docs/get-started/install" repoUrl={repoUrl} />
    <a className="skip" href="#main">Skip to content</a>
    <div className="site">
      <SiteBar groups={groups} repoUrl={repoUrl} />
      {children}
      <SiteFooter repoUrl={repoUrl} analyticsId={analyticsId} />
    </div>
  </>
}
