import type { Metadata } from 'next'
import type { ReactNode } from 'react'
import { content } from '../lib/content/load'
import './assets/css/main.css'

export const metadata: Metadata = { icons: [{ url: '/favicon.svg', type: 'image/svg+xml' }] }

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="en" data-design="camp" suppressHydrationWarning>
      <head>
        <script src="/appearance.js"></script>
        {content().installer.desktop && <script src="/system.js"></script>}
      </head>
      <body>{children}</body>
    </html>
  )
}
