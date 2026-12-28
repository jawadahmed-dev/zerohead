// The installer switches of content/installer.yml, read when the site is built. `ready:` picks
// the words of content/install/ and the Install page, and whether the build serves /install.sh;
// `macos_windows:` (only with ready: true) adds the macOS and Windows commands to them
// (content/install/ready-everywhere.yml, content/docs/1.get-started/1.install-everywhere.md) and
// whether the build serves /install.ps1; `desktop:` (only with both) leads with the desktop app's
// downloads (content/install/desktop.yml, content/docs/1.get-started/1.install-desktop.md), serves
// /system.js, and selects the `::if-desktop` parts of the other pages. Only the words in use reach the build.
import { readFileSync } from 'node:fs'

const file = readFileSync(new URL('./content/installer.yml', import.meta.url), 'utf8')
function flag(name: string): boolean {
  const value = file.match(new RegExp(`^${name}:\\s*(\\w+)\\s*$`, 'm'))?.[1]
  if (value !== 'true' && value !== 'false') throw new Error(`content/installer.yml must say ${name}: true or ${name}: false`)
  return value === 'true'
}

export const installerReady = flag('ready')
export const macosWindowsReady = flag('macos_windows')
if (macosWindowsReady && !installerReady) throw new Error('content/installer.yml: macos_windows: true needs ready: true')
export const desktopReady = flag('desktop')
if (desktopReady && !macosWindowsReady) throw new Error('content/installer.yml: desktop: true needs macos_windows: true')

// The Install page and the install words in use; the others never reach the build.
export const installPage = !installerReady ? '1.install-coming.md' : desktopReady ? '1.install-desktop.md' : macosWindowsReady ? '1.install-everywhere.md' : '1.install.md'
export const installWords = !installerReady ? 'coming.yml' : desktopReady ? 'desktop.yml' : macosWindowsReady ? 'ready-everywhere.yml' : 'ready.yml'
