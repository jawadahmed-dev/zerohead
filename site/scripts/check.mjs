// Run after generate. The optional screenshot folder is outside the deployment.
import assert from 'node:assert/strict'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { audit } from './audit.mjs'
import { exportedRoutes, run } from './csp.mjs'
import { localSite } from './local-site.mjs'

const root = fileURLToPath(new URL('../', import.meta.url))
const staged = process.env.ZEROHEAD_CHECK_DIR ? resolve(process.env.ZEROHEAD_CHECK_DIR) : join(root, '.output')
const output = join(staged, 'public')
const report = JSON.parse(await readFile(join(staged, 'build-report.json'), 'utf8'))
const { installer: flags, repoUrl, analyticsId } = report
const tokenNames = [...new Set([...(await readFile(join(root, 'node_modules/@zerohead/design/tokens.css'), 'utf8'))
  .matchAll(/(--[\w-]+)\s*:/g)].map(match => match[1]))]
const shots = process.argv[2] && resolve(process.argv[2])
if (shots) await mkdir(shots, { recursive: true })

const pagesOfBuild = report.paths
assert.equal(pagesOfBuild.length, 67)
const { policy, buildId, rules, longest } = await run(output, true, exportedRoutes(pagesOfBuild), Boolean(analyticsId))
assert.equal(buildId, report.buildId)
assert.equal(rules, report.csp.rules)
assert.equal(longest, report.csp.longest)
const scanned = await audit(output, report)
const served = await localSite(output, { seed: true })
const { url } = served
const origin = new URL(url).origin
const browser = await chromium.launch().catch(async error => { await served.close(); throw error })
const failures = []
const fail = message => failures.push(message)
const INSTALL = '/docs/get-started/install'
const missing = '/no-such-page/deep'
const installer = flags.ready ? 'on' : 'off'
const everywhere = flags.macos_windows
const desktop = flags.desktop
const caseName = repoUrl ? 'public' : 'private'

// Set while the policy probe breaks the policy on purpose (its console error is expected).
const expectViolation = { on: false }
// Set while the beacon probe loads a stand-in for Cloudflare's script (a request to another address).
const expectBeacon = { on: false }

async function open(scheme, viewport = { width: 1440, height: 900 }, extra = {}) {
  const context = await browser.newContext({ colorScheme: scheme, viewport, ...extra })
  // The question about cookies has a check of its own.
  if (analyticsId) await context.addInitScript(() => { try { localStorage.setItem('zerohead.analytics', 'no') } catch {} })
  const page = await context.newPage()
  const label = `${scheme} ${viewport.width}`
  page.on('console', m => ['error', 'warning'].includes(m.type()) && !(m.text().includes('404') && new URL(page.url()).pathname === missing) && !expectViolation.on && fail(`[${label}] console error on ${page.url()}: ${m.text()}`))
  page.on('pageerror', e => fail(`[${label}] page error on ${page.url()}: ${e.message}`))
  page.on('request', r => {
    const u = new URL(r.url())
    if (!['data:', 'blob:'].includes(u.protocol) && u.origin !== origin && !(expectBeacon.on && u.hostname === 'static.cloudflareinsights.com')) fail(`[${label}] request to another address: ${r.url()}`)
    if (/sql_dump|\.wasm/.test(u.pathname)) fail(`[${label}] the browser loaded the content database: ${u.pathname}`)
  })
  page.on('response', r => {
    if (r.status() >= 400 && new URL(r.url()).pathname !== missing) fail(`[${label}] ${r.status()} for ${r.url()}`)
    // Every page the site answers, the 404 page included, carries both headers.
    if (new URL(r.url()).origin === origin && (r.headers()['content-type'] ?? '').startsWith('text/html')) {
      if (r.headers()['content-security-policy'] !== policy) fail(`[${label}] wrong Content-Security-Policy on ${r.url()}`)
      if (r.headers()['x-zerohead-build'] !== buildId) fail(`[${label}] wrong build ID on ${r.url()}`)
    }
  })
  // Any violation fails (the probe below sets __cspExpect while it breaks the policy on purpose).
  await context.exposeFunction('__cspViolation', d => fail(`[${label}] Content-Security-Policy violation on ${page.url()}: ${d}`))
  await context.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (e) => {
      if (!window.__cspExpect) window.__cspViolation(`${e.violatedDirective} blocked ${e.blockedURI}`)
    })
  })
  // A prefetch the browser drops when the page changes is not a failure.
  page.on('requestfailed', r => extra.javaScriptEnabled !== false && r.failure()?.errorText !== 'net::ERR_ABORTED' && !expectViolation.on && fail(`[${label}] request failed: ${r.url()} (${r.failure()?.errorText})`))
  return { context, page }
}

// Every colour on screen must be a token value (or transparent).
async function colours(page, where) {
  const bad = await page.evaluate((tokenNames) => {
    const probe = document.createElement('i')
    document.body.append(probe)
    const norm = (v) => {
      probe.style.color = ''
      probe.style.color = v
      return getComputedStyle(probe).color
    }
    const root = getComputedStyle(document.documentElement)
    const tokens = new Set()
    for (const name of tokenNames) {
      const v = root.getPropertyValue(name).trim()
      if (v && /^(#|rgb)/.test(v)) tokens.add(norm(v))
    }
    const allowed = new Set([...tokens, 'rgba(0, 0, 0, 0)'])
    // 44 px is the corner of the drawn phone.
    const radii = new Set(['0px', '50%', '44px'])
    for (const name of tokenNames.filter(n => n.startsWith('--rounded-'))) radii.add(root.getPropertyValue(name).trim())
    const out = new Set()
    for (const el of document.querySelectorAll('body *')) {
      if (el === probe) continue
      const cs = getComputedStyle(el)
      if (cs.display === 'none' || cs.visibility === 'hidden') continue
      const r = el.getBoundingClientRect()
      if (!r.width || !r.height) continue
      const check = (prop, value) => {
        if (value && value !== 'none' && !allowed.has(value) && !value.startsWith('url(')) {
          out.add(`${prop} ${value} on <${el.tagName.toLowerCase()} class="${el.getAttribute('class') ?? ''}">`)
        }
      }
      if ([...el.childNodes].some(n => n.nodeType === 3 && n.textContent.trim())) check('color', cs.color)
      check('background-color', cs.backgroundColor)
      for (const corner of ['TopLeft', 'TopRight', 'BottomRight', 'BottomLeft']) {
        const r = cs[`border${corner}Radius`]
        if (!radii.has(r)) out.add(`corner ${r} on <${el.tagName.toLowerCase()} class="${el.getAttribute('class') ?? ''}">`)
      }
      for (const side of ['Top', 'Right', 'Bottom', 'Left']) {
        if (parseFloat(cs[`border${side}Width`]) > 0 && cs[`border${side}Style`] !== 'none') check('border-color', cs[`border${side}Color`])
      }
      if (cs.outlineStyle !== 'none' && parseFloat(cs.outlineWidth) > 0) check('outline-color', cs.outlineColor)
      if (el instanceof SVGElement) {
        if (cs.fill !== 'none' && !cs.fill.startsWith('url')) check('fill', cs.fill)
        if (cs.stroke !== 'none') check('stroke', cs.stroke)
      }
      for (const pseudo of ['::before', '::after']) {
        const ps = getComputedStyle(el, pseudo)
        if (ps.content === 'none' || ps.display === 'none') continue
        check(`${pseudo} background-color`, ps.backgroundColor)
        if (parseFloat(ps.borderTopWidth) > 0) check(`${pseudo} border-color`, ps.borderTopColor)
      }
      if (cs.boxShadow !== 'none') {
        for (const c of cs.boxShadow.match(/rgba?\([^)]*\)|oklab\([^)]*\)|#\w+/g) ?? []) check('box-shadow', c)
      }
    }
    probe.remove()
    return [...out].slice(0, 15)
  }, tokenNames)
  for (const b of bad) fail(`${where}: not a token: ${b}`)
}

async function fonts(page, where) {
  const ok = await page.evaluate(async () => {
    await document.fonts.ready
    const loaded = [...document.fonts].filter(f => f.status === 'loaded').map(f => f.family.replaceAll('"', ''))
    // The code font loads only on a page that shows code.
    const title = document.documentElement.dataset.design === 'photocopy' ? 'Anton' : 'Bricolage Grotesque'
    const used = ['Figtree', title, ...([...document.querySelectorAll('pre, code')].some(code => code.checkVisibility()) ? ['IBM Plex Mono'] : [])]
    return used.filter(f => !loaded.includes(f))
  })
  if (ok.length) fail(`${where}: fonts not loaded: ${ok.join(', ')}`)
}

// Tab through the page: every visible link and button gets focus, with a visible ring.
async function keyboard(page, where) {
  await page.evaluate(() => {
    document.activeElement?.blur()
    document.body.focus()
    document.querySelectorAll('[data-tabbed]').forEach(element => delete element.dataset.tabbed)
  })
  const targets = await page.evaluate(() => [...document.querySelectorAll('a[href], button')]
    .filter((el) => {
      const r = el.getBoundingClientRect()
      return r.width && r.height && getComputedStyle(el).visibility !== 'hidden' && !el.closest('[aria-hidden="true"]')
    }).length)
  const reached = new Set()
  for (let i = 0; i < targets + 10; i++) {
    await page.keyboard.press('Tab')
    const info = await page.evaluate(() => {
      const el = document.activeElement
      if (!el || el === document.body) return null
      const cs = getComputedStyle(el)
      const ring = (cs.outlineStyle !== 'none' && parseFloat(cs.outlineWidth) >= 2) || cs.boxShadow !== 'none'
      if (!el.dataset.tabbed) el.dataset.tabbed = String(Math.random())
      return { id: el.dataset.tabbed, ring, text: (el.textContent || el.getAttribute('aria-label') || '').trim().slice(0, 40) }
    })
    if (!info) continue
    if (!info.ring) fail(`${where}: no visible focus ring on "${info.text}"`)
    reached.add(info.id)
  }
  const missed = await page.evaluate(() => [...document.querySelectorAll('a[href], button')]
    .filter((el) => {
      const r = el.getBoundingClientRect()
      return r.width && r.height && getComputedStyle(el).visibility !== 'hidden' && !el.dataset.tabbed
    }).map(el => (el.textContent || el.getAttribute('aria-label') || '').trim().slice(0, 40)))
  if (missed.length) fail(`${where}: Tab never reached: ${missed.join(' | ')}`)
}

async function noSideScroll(page, where) {
  const over = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
  if (over > 0) fail(`${where}: the page scrolls sideways by ${over}px`)
}

// Compare the hit boxes and visible icons, before and after a change of theme.
async function headerLayout(page) {
  return page.locator('header.bar :is(a, button, .i, .mark)').evaluateAll(elements =>
    elements.filter(el => el.getClientRects().length).map(el => {
      const { x, y, width, height } = el.getBoundingClientRect()
      return [x, y, width, height]
    }))
}

// Light and dark keep the header in place, and the choice is kept.
async function switchTheme(page, where) {
  await page.evaluate(() => document.fonts.ready)
  const layout = await headerLayout(page)
  const initial = await page.evaluate(() => getComputedStyle(document.documentElement).colorScheme)
  const opposite = initial === 'light' ? 'dark' : 'light'
  async function toggle(theme) {
    await page.locator('header.bar').getByRole('button', { name: `Use ${theme} theme` }).click({ timeout: 5000 })
    if (where === 'reduced motion' && await page.evaluate(() => document.documentElement.hasAttribute('data-appearance-reveal'))) {
      fail('reduced motion: appearance change should be instant')
    }
    await page.waitForFunction(() => !document.documentElement.hasAttribute('data-appearance-reveal'))
    const next = await headerLayout(page)
    if (JSON.stringify(next) !== JSON.stringify(layout)) {
      fail(`${where}: header shifted to ${theme} ${JSON.stringify({ layout, next })}`)
    }
  }
  await toggle(opposite)
  await colours(page, `${where} switched to ${opposite}`)
  await page.reload({ waitUntil: 'networkidle' })
  if (!await page.evaluate(mode => !document.documentElement.dataset.design &&
    document.documentElement.dataset.theme === mode && getComputedStyle(document.documentElement).colorScheme === mode, opposite)) {
    fail(where + ': the choice of theme did not persist')
  }
  await toggle(initial)
  // The other look: its colours, its fonts, and the words clear of its hills.
  for (const [name, design] of [['Photocopy', 'photocopy'], ['Ashfall', undefined]]) {
    await page.locator('header.bar').getByRole('button', { name: `Use the ${name} look` }).click({ timeout: 5000 })
    await page.waitForFunction(() => !document.documentElement.hasAttribute('data-appearance-reveal'))
    if (await page.evaluate(() => document.documentElement.dataset.design) !== design) fail(`${where}: ${name} did not apply`)
    if (design) {
      await fonts(page, `${where} in ${name}`)
      await colours(page, `${where} in ${name}`)
      if (await page.locator('.hero').count()) await clearOfHills(page, `${where} in ${name}`)
      if (shots) await page.screenshot({ path: `${shots}/${where.replace(/\W+/g, '-')}-photocopy-${initial}.png`, fullPage: true })
    }
  }
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }))
}

/** The hills reach both edges of a wide window, and the words over them stay clear of them. */
async function hillsReachBothEdges(page, where) {
  const gaps = await page.evaluate(() => ['.hero', '.closing'].filter((name) => {
    const section = document.querySelector(name).getBoundingClientRect()
    const pieces = [...document.querySelectorAll(`${name} > .ridge > .ridge-art`)].flatMap((art) => {
      const { left, right, width } = art.getBoundingClientRect()
      const more = ['::before', '::after'].filter((side) => getComputedStyle(art, side).backgroundImage !== 'none')
      return [[left, right], ...more.map((side) => side === '::before' ? [left - 2 * width + 2, right - 2 * width + 2] : [left + 2 * width - 2, right + 2 * width - 2])]
    }).sort((a, b) => a[0] - b[0])
    let covered = section.left
    for (const [left, right] of pieces) if (left <= covered + 0.5) covered = Math.max(covered, right)
    return covered < section.right - 0.5
  }))
  if (gaps.length) fail(`${where}: the hills end before the edge in ${gaps.join(', ')}`)
}

// The words of the first and the last screen stay clear of the hills, where their contrast is too low.
async function clearOfHills(page, where) {
  const over = await page.evaluate(async () => {
    const image = new Image()
    image.src = getComputedStyle(document.querySelector('.hero .ridge-art')).backgroundImage.slice(5, -2)
    await image.decode()
    const canvas = document.createElement('canvas')
    canvas.width = 450
    canvas.height = 219
    const context = canvas.getContext('2d')
    context.drawImage(image, 0, 0, canvas.width, canvas.height)
    const { data } = context.getImageData(0, 0, canvas.width, canvas.height)
    const arts = [...document.querySelectorAll(':is(.hero, .closing) > .ridge > .ridge-art')].flatMap((art) => {
      const box = art.getBoundingClientRect()
      return [-1, 0, 1].map((n) => [{ left: box.left + n * (2 * box.width - 2), top: box.top, width: box.width, height: box.height }, art.classList.contains('ridge-left')])
    })
    const out = []
    for (const element of document.querySelectorAll(':is(.hero, .closing) :is(h1, h2, .lede, .under-title, .more-link, .hero-note, .status, summary, .download :is(p, a, li))')) {
      const range = document.createRange()
      range.selectNodeContents(element)
      for (const line of range.getClientRects()) {
        for (const [box, turned] of arts) {
          for (let x = line.left; x <= line.right; x += 6) {
            let across = (x - box.left) / box.width
            const down = (line.bottom - box.top) / box.height
            if (!line.width) continue
            if (across < 0 || across >= 1 || down < 0 || down >= 1) continue
            if (turned) across = 1 - across
            const at = Math.floor(down * canvas.height) * canvas.width + Math.min(canvas.width - 1, Math.floor(across * canvas.width))
            if (data[at * 4 + 3] > 128) out.push(element.className || element.tagName)
          }
        }
      }
    }
    return [...new Set(out)]
  })
  if (over.length) fail(`${where}: on the hills: ${over.join(', ')}`)
}

try {
await checkHttp()
for (const scheme of ['dark', 'light']) {
  // Computer width.
  {
    const { context, page } = await open(scheme, { width: 1440, height: 900 }, { permissions: ['clipboard-read', 'clipboard-write'] })
    await page.goto(url + '/', { waitUntil: 'networkidle' })
    await switchTheme(page, scheme)
    await fonts(page, `${scheme} home`)
    await colours(page, `${scheme} home`)
    if (shots) await page.screenshot({ path: `${shots}/home-1440-${scheme}.png`, fullPage: true })
    if (shots && scheme === 'dark') await page.screenshot({ path: `${shots}/home-top-1440-${caseName}-${installer}.png` })
    await keyboard(page, `${scheme} home`)

    // Follow "Get started" (client-side navigation).
    await page.locator('header.bar').getByRole('link', { name: 'Get started', exact: true }).click()
    await page.waitForURL(url + INSTALL)
    await page.getByRole('heading', { level: 1, name: 'Install' }).waitFor()
    await page.goto(url + INSTALL, { waitUntil: 'networkidle' })
    await fonts(page, `${scheme} install`)
    await colours(page, `${scheme} install`)
    if (shots) await page.screenshot({ path: `${shots}/install-1440-${scheme}.png`, fullPage: true })
    if (shots && scheme === 'dark') await page.screenshot({ path: `${shots}/install-top-1440-${caseName}-${installer}.png` })
    await keyboard(page, `${scheme} install`)

    // /install.sh is served once the installer is on, and is not before.
    const script = await page.request.get(url + '/install.sh')
    if (installer === 'on' && script.status() !== 200) fail(`${scheme}: /install.sh answered ${script.status()}`)
    if (installer === 'off' && script.status() !== 404) fail(`${scheme}: /install.sh answered ${script.status()} with the installer off`)
    // /install.ps1 likewise with the macOS and Windows switch. `irm` reads it as text whatever its
    // content type (scripts/test-install.ps1 serves it as application/octet-stream).
    const ps1 = await page.request.get(url + '/install.ps1')
    if (everywhere && ps1.status() !== 200) fail(`${scheme}: /install.ps1 answered ${ps1.status()}`)
    if (!everywhere && ps1.status() !== 404) fail(`${scheme}: /install.ps1 answered ${ps1.status()} with macOS and Windows off`)

    // Copy button (a code block on Sign in, there in both positions).
    await page.goto(url + '/docs/get-started/sign-in', { waitUntil: 'networkidle' })
    await page.locator('.code-block', { hasText: 'zerohead sign-in' }).first().locator('.copy').click()
    const copied = await page.evaluate(() => navigator.clipboard.readText())
    if (!copied.includes('zerohead sign-in')) fail(`${scheme}: the copy button copied ${JSON.stringify(copied)}`)

    // Search: Ctrl K opens it, typing finds pages, Enter follows a result, Escape closes it.
    await page.keyboard.press('Control+k')
    const input = page.getByPlaceholder('Search the docs')
    await input.waitFor()
    await input.fill('budget')
    const result = page.locator('[role="option"][href="/docs/using-zerohead/budgets-and-approvals"]')
    await result.waitFor()
    await page.waitForTimeout(600) // let the list settle (it re-sorts as results come in) and the box finish opening
    await colours(page, `${scheme} search open`)
    if (shots && scheme === 'dark') await page.screenshot({ path: `${shots}/search-1440-${scheme}.png` })
    await input.press('ArrowDown')
    await input.press('ArrowUp')
    await input.press('Enter')
    await page.waitForFunction(() => location.pathname === '/docs/using-zerohead/budgets-and-approvals')
    await page.goBack({ waitUntil: 'load' })
    await page.waitForURL(url + '/docs/get-started/sign-in')
    await page.goForward({ waitUntil: 'load' })
    await page.getByRole('heading', { level: 1, name: 'Budgets and approvals' }).waitFor()
    await page.reload({ waitUntil: 'networkidle' })
    await page.keyboard.press('Control+k')
    await input.waitFor()
    await page.keyboard.press('Escape')
    await input.waitFor({ state: 'hidden' })

    // A second docs page through the tree.
    await page.goto(url + '/docs/using-zerohead/connectors', { waitUntil: 'networkidle' })
    await page.locator('.tree a', { hasText: 'Codex' }).click()
    await page.waitForURL(url + '/docs/agents/codex')
    await page.getByRole('heading', { level: 1, name: 'Codex' }).waitFor()
    await colours(page, `${scheme} codex`)
    await page.locator('.tree a', { hasText: 'Cursor' }).click()
    await page.waitForURL(url + '/docs/agents/cursor')
    await page.getByRole('heading', { level: 1, name: 'Cursor' }).waitFor()

    // The policy is enforced: an inline script it has no hash for does not run.
    await page.goto(url + '/', { waitUntil: 'networkidle' })
    expectViolation.on = true
    const probe = await page.evaluate(async () => {
      window.__cspExpect = true
      const blocked = new Promise(resolve => document.addEventListener('securitypolicyviolation', () => resolve(true), { once: true }))
      const script = document.createElement('script')
      script.textContent = 'window.__cspRan = true'
      document.head.append(script)
      const sawViolation = await Promise.race([blocked, new Promise(r => setTimeout(() => r(false), 1000))])
      window.__cspExpect = false
      return { ran: window.__cspRan === true, sawViolation }
    })
    expectViolation.on = false
    if (probe.ran || !probe.sawViolation) fail(`${scheme}: the policy did not block an inline script (ran ${probe.ran}, violation seen ${probe.sawViolation})`)

    // Cloudflare's analytics tag (seen on the live page) is allowed, and nothing else of its host is.
    // The scripts are stand-ins served by the browser's own route, with no real request.
    await page.route('https://static.cloudflareinsights.com/**', r => r.fulfill({ contentType: 'text/javascript', headers: { 'Access-Control-Allow-Origin': '*' }, body: 'window.beaconStandInRan = true' }))
    const loadScript = src => page.evaluate(src => new Promise((resolve) => {
      const script = document.createElement('script')
      script.type = 'module'
      script.crossOrigin = 'anonymous'
      script.src = src
      script.onload = () => resolve(true)
      script.onerror = () => resolve(false)
      document.head.append(script)
    }), src)
    expectBeacon.on = true
    if (!(await loadScript('https://static.cloudflareinsights.com/beacon.min.js/vTEST')) || !(await page.evaluate(() => window.beaconStandInRan))) fail(`${scheme}: the policy blocks Cloudflare's analytics script`)
    expectViolation.on = true
    await page.evaluate(() => { window.__cspExpect = true })
    if (await loadScript('https://static.cloudflareinsights.com/other.js')) fail(`${scheme}: the policy lets another script of Cloudflare's analytics host run`)
    await page.evaluate(() => { window.__cspExpect = false })
    expectViolation.on = false
    expectBeacon.on = false



    // /docs opens Install; an unknown address answers 404 with the 404 page.
    await page.goto(url + '/docs', { waitUntil: 'networkidle' })
    if (new URL(page.url()).pathname !== INSTALL) fail(`${scheme}: /docs went to ${page.url()}`)
    const res = await page.goto(url + missing, { waitUntil: 'networkidle' })
    if (res.status() !== 404) fail(`${scheme}: unknown address answered ${res.status()}`)
    if (!(await page.getByText('There is no page here.').isVisible())) fail(`${scheme}: the 404 page is missing its words`)
    await context.close()
  }

  // Phone width.
  {
    const { context, page } = await open(scheme, { width: 360, height: 780 }, { hasTouch: true, isMobile: true })
    await page.goto(url + '/', { waitUntil: 'networkidle' })
    await switchTheme(page, scheme + ' phone')
    await noSideScroll(page, `${scheme} 360 home`)
    if (shots) await page.screenshot({ path: `${shots}/home-360-${scheme}.png`, fullPage: true })
    if (shots && scheme === 'dark') await page.screenshot({ path: `${shots}/home-top-360-${caseName}-${installer}.png` })
    await page.goto(url + INSTALL, { waitUntil: 'networkidle' })
    await noSideScroll(page, `${scheme} 360 install`)
    if (shots) await page.screenshot({ path: `${shots}/install-360-${scheme}.png`, fullPage: true })
    if (shots && scheme === 'dark') await page.screenshot({ path: `${shots}/install-top-360-${caseName}-${installer}.png` })

    // Focus returns to the menu button: after Escape, and after a search opened from the menu.
    const menuButton = page.locator('.menu-btn')
    const focusedIsMenu = () => page.evaluate(() => document.activeElement?.classList.contains('menu-btn'))
    await menuButton.click()
    await page.locator('#site-menu a').first().focus()
    await page.keyboard.press('Escape')
    await page.locator('#site-menu').waitFor({ state: 'hidden' })
    if (!(await focusedIsMenu())) fail(`${scheme} 360: Escape on the menu did not return focus to the menu button`)
    await menuButton.click()
    await page.locator('#site-menu').getByRole('button', { name: 'Search the docs' }).click()
    await page.getByPlaceholder('Search the docs').waitFor()
    await page.keyboard.press('Escape')
    await page.getByPlaceholder('Search the docs').waitFor({ state: 'hidden' })
    await page.waitForTimeout(300)
    if (!(await focusedIsMenu())) fail(`${scheme} 360: closing search opened from the menu did not return focus to the menu button`)
    await page.getByRole('button', { name: 'Menu' }).click()
    await page.locator('#site-menu .tree a', { hasText: 'Sign in' }).click()
    await page.waitForURL(url + '/docs/get-started/sign-in')
    await page.locator('#site-menu').waitFor({ state: 'hidden', timeout: 3000 }).catch(() => fail(`${scheme} 360: the menu stayed open after a link`))
    await noSideScroll(page, `${scheme} 360 sign in`)
    await context.close()
  }
}

// The ridge stays local, and nothing on the home page moves with reduced motion.
{
  const { context, page } = await open('dark', { width: 1440, height: 900 }, { reducedMotion: 'reduce' })
  await page.goto(url + '/', { waitUntil: 'networkidle' })
  const uiLayout = async () => ({
    header: await headerLayout(page),
    hero: await page.locator('.hero, .hero h1, .hero .acts, .hero .acts a').evaluateAll(elements =>
      elements.map(element => {
        const { x, y, width, height } = element.getBoundingClientRect()
        return [x, y, width, height]
      })),
  })
  for (const width of [360, 701, 1440, 1727, 2000, 2330, 2560, 3440, 3840, 5120]) {
    await page.setViewportSize({ width, height: 900 })
    await clearOfHills(page, `${width}px`)
    await hillsReachBothEdges(page, `${width}px`)
  }
  for (const width of [320, 360, 375, 380, 381, 640, 641, 700, 701, 768, 1140, 1141, 1240, 1241, 1280, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    await page.evaluate(() => document.fonts.ready)
    const layout = await uiLayout()
    if (layout.header.some(([x, , w]) => x < 0 || x + w > width)) fail('header overflows at ' + width)
    await clearOfHills(page, `${width}px`)
    for (const theme of ['light', 'dark']) {
      await page.getByRole('button', { name: `Use ${theme} theme` }).click()
      const after = await uiLayout()
      if (JSON.stringify(after) !== JSON.stringify(layout)) {
        fail(`geometry changed at ${width}px in ${theme}: ${JSON.stringify({ layout, after })}`)
      }
      await noSideScroll(page, `${width}px ${theme}`)
    }
  }
  await page.setViewportSize({ width: 1440, height: 900 })
  await switchTheme(page, 'reduced motion')
  if (await page.locator('.hero').getByRole('link', { name: 'Try it below' }).getAttribute('href') !== '#stage') fail('missing link to the sample')
  if (await page.locator('.platforms a').count() !== 6) fail('expected six agent guides')
  const moving = await page.evaluate(() => document.getAnimations().some(a => a.playState === 'running'))
  if (moving) fail('reduced motion: the home page still animates')
  await context.close()
}

await checkCanonicalPages()
await checkFirstPaint()
await checkDemos()
await checkInstallControls()
await checkDownloads()
await checkSearchStates()
await checkAnalytics()
await measureBundle()
} catch (e) {
  fail(`stopped: ${e.message.split('\n')[0]} at ${e.stack.split('\n').find(l => l.includes('check.mjs'))?.trim()}`)
}

await browser.close()
await served.close()
if (failures.length) {
  console.error([...new Set(failures)].join('\n'))
  console.error(`\n${new Set(failures).size} failure(s).`)
  process.exitCode = 1
} else {
  console.log(`Browser checks passed (${caseName}, installer ${installer}, macOS and Windows ${everywhere ? 'on' : 'off'}, desktop app ${desktop ? 'on' : 'off'}). ${pagesOfBuild.length} canonical pages and 404 in light and dark, 16 header widths, ${scanned} files audited.`)
}

async function checkHttp() {
  for (const [path, location, code] of [
    ['/docs', INSTALL, 301], ['/docs/', INSTALL, 301],
    ['/docs/get-started/quickstart', INSTALL, 301],
    ['/docs/get-started/build-from-source', '/docs/contributing/build-from-source', 301],
    ['/docs/get-started/pair-a-browser', '/docs/get-started/sign-in', 301],
    ['/docs/using-zerohead/remote-access', '/docs/using-zerohead/account-and-devices', 301],
    [INSTALL + '/', INSTALL, 307], [INSTALL + '.html', INSTALL, 307],
    ['/stats/', '/stats', 307], ['/404.html', '/404', 307],
  ]) {
    const response = await fetch(url + path, { redirect: 'manual' })
    assert.equal(response.status, code, path)
    assert.equal(response.headers.get('location'), location, path)
    await response.body?.cancel()
  }

  for (const [path, type] of [['/llms.txt', 'text/plain'], ['/llms-full.txt', 'text/plain'],
    ['/sitemap.xml', 'application/xml'], ['/robots.txt', 'text/plain'], ['/search.json', 'application/json']]) {
    const response = await fetch(url + path)
    assert.equal(response.status, 200, path)
    assert.match(response.headers.get('content-type'), new RegExp('^' + type), path)
    assert.ok((await response.text()).length, path)
  }

  for (const [path, status] of [['/?probe=1', 200], [INSTALL + '?probe=1', 200], ['/stats', 200], [missing, 404]]) {
    const response = await fetch(url + path)
    assert.equal(response.status, status, path)
    assert.equal(response.headers.get('content-security-policy'), policy, path)
    assert.equal(response.headers.get('x-zerohead-build'), buildId, path)
    if (status === 404) assert.equal(await response.text(), await readFile(join(output, '404.html'), 'utf8'))
    else await response.body?.cancel()
  }

  for (const path of ['/install.sh', '/install.ps1']) {
    const response = await fetch(url + path)
    const enabled = flags.scripts.includes(path)
    assert.equal(response.status, enabled ? 200 : 404, path)
    if (enabled) assert.deepEqual(Buffer.from(await response.arrayBuffer()), await readFile(join(output, path)))
    else await response.body?.cancel()
  }

  const latest = await fetch(url + '/download/latest/linux-x86_64', { method: 'HEAD' })
  assert.equal(latest.status, 200)
  assert.equal(latest.headers.get('cache-control'), 'public, max-age=300')
  const archive = url + '/download/releases/0.0.0/zerohead-0.0.0-linux-x86_64.tar.gz'
  const head = await fetch(archive, { method: 'HEAD' })
  assert.equal(head.status, 200)
  assert.equal(head.headers.get('cache-control'), 'public, max-age=31536000, immutable')
  const range = await fetch(archive, { headers: { range: 'bytes=2-5', 'x-zerohead-check': '1' } })
  assert.equal(range.status, 206)
  assert.equal(range.headers.get('content-range'), 'bytes 2-5/10')
  assert.equal(await range.text(), '2345')
  assert.equal((await fetch(archive, { method: 'POST' })).status, 405)
  assert.equal((await fetch(url + '/download/missing')).status, 404)
  const total = async () => {
    const response = await fetch(url + '/api/downloads')
    assert.equal(response.status, 200)
    assert.notEqual(response.headers.get('cache-control'), 'no-store', 'D1 fallback')
    return await response.json()
  }
  assert.deepEqual(await total(), { total: 45 })
  assert.equal((await fetch(url + '/api/stats')).status, 403)
  for (const agent of ['curl/8.18.0', 'zerohead-install']) {
    const download = await fetch(archive, { headers: { 'user-agent': agent } })
    assert.equal(download.status, 200)
    assert.equal(await download.text(), '0123456789')
  }
  for (let i = 0; ; i++) {
    const now = await total()
    if (now.total === 46 || i === 15) { assert.deepEqual(now, { total: 46 }); break }
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  console.log('Wrangler: redirects, file MIME types, CSP, installer bytes, R2 range and D1 45 → 46 downloads verified.')
}

async function checkCanonicalPages() {
  for (const scheme of ['dark', 'light']) {
    const { context, page } = await open(scheme, { width: 1440, height: 900 }, { reducedMotion: 'reduce' })
    for (const path of [...pagesOfBuild, '/404']) {
      const response = await page.goto(url + path, { waitUntil: 'load' })
      assert.equal(response.status(), 200, path)
      assert.equal(response.headers()['content-security-policy'], policy, path)
      assert.equal(await page.getByRole('heading', { level: 1 }).count(), 1, path)
      await page.waitForFunction(() => Boolean(window.next))
    }
    await context.close()
  }

  const context = await browser.newContext({ javaScriptEnabled: false })
  const page = await context.newPage()
  const fragment = '/docs/using-zerohead/companies-and-agents#archive-restore-and-delete'
  await page.goto(url + fragment)
  assert.equal(await page.locator('#archive-restore-and-delete').innerText(), 'Archive, restore and delete')
  assert.equal(await page.getByRole('navigation', { name: 'Docs' }).isVisible(), true)
  await context.close()
}

async function checkFirstPaint() {
  for (const scheme of ['dark', 'light']) {
    const saved = scheme === 'dark' ? 'light' : 'dark'
    const { context, page } = await open(scheme, { width: 360, height: 780 }, { reducedMotion: 'reduce' })
    // One look that the site has, and one that is gone.
    const design = scheme === 'dark' ? 'photocopy' : 'alpine'
    await context.addInitScript(([saved, design]) => {
      localStorage.setItem('zerohead.design', design)
      localStorage.setItem('zerohead.theme', saved)
    }, [saved, design])
    let resume
    const bundles = new Promise(resolve => { resume = resolve })
    await page.route('**/_next/**/*.js', async route => {
      await bundles
      await route.continue()
    })
    try {
      for (const path of ['/', INSTALL, '/changelog', missing]) {
        await page.goto(url + path, { waitUntil: 'commit' })
        await page.getByRole('heading', { level: 1 }).waitFor()
        await page.waitForFunction(([saved, design]) => (document.documentElement.dataset.design ?? 'alpine') === design &&
          getComputedStyle(document.documentElement).colorScheme === saved &&
          performance.getEntriesByName('first-contentful-paint').length === 1, [saved, design])
      }
    } finally {
      resume()
      await page.unrouteAll({ behavior: 'wait' })
      await context.close()
    }
  }

  const { context, page } = await open('light', { width: 360, height: 780 }, { reducedMotion: 'reduce' })
  await context.addInitScript(() => {
    Object.defineProperty(window, 'localStorage', { get: () => { throw new DOMException('Blocked', 'SecurityError') } })
  })
  await page.goto(url + '/', { waitUntil: 'networkidle' })
  const appearance = () => page.evaluate(() => [
    document.documentElement.dataset.design ?? 'ashfall', getComputedStyle(document.documentElement).colorScheme,
  ])
  assert.deepEqual(await appearance(), ['ashfall', 'light'])
  await page.getByRole('button', { name: 'Use dark theme' }).click()
  await page.getByRole('button', { name: 'Use the Photocopy look' }).click()
  assert.deepEqual(await appearance(), ['photocopy', 'dark'])
  await page.reload({ waitUntil: 'networkidle' })
  assert.deepEqual(await appearance(), ['ashfall', 'light'])
  await context.close()
}

async function checkDemos() {
  const { context, page } = await open('dark', { width: 1440, height: 900 }, { reducedMotion: 'reduce' })
  await page.goto(url + '/', { waitUntil: 'networkidle' })
  const click = (selector, name) => page.locator(selector).getByRole('button', { name, exact: true }).click()
  const visible = async (selector, text) => assert.ok(await page.locator(selector).getByText(text).first().isVisible(), text)
  const stage = '#stage'
  const headline = async text => assert.equal(await page.locator(`${stage} .sample-now h3`).innerText(), text)
  const show = name => page.locator(`${stage} .sample-dock`).getByRole('button', { name }).click()
  await headline('Two things need you.')
  await click(stage, 'Approve')
  await visible(stage, 'You approved it. Dee sent the reply to Marta.')
  await headline('One thing needs you.')
  await click(stage, 'Slate')
  await visible(stage, 'You answered Cy: Slate. It goes to print.')
  await headline('Two agents are at work.')
  await show('Tasks')
  await visible(stage, 'You picked Slate')
  await show('Library')
  await visible(stage, 'How we talk to customers')
  await show(/^Ada/)
  await visible(stage, 'On it. I gave Cy the cover')
  await show('Today')
  await click(stage, 'Start over')
  await headline('Two things need you.')
  await show(/^Dee/)
  await click(stage, 'Reject')
  await visible(stage, 'You rejected it. Nothing was sent to Marta.')
  await click(stage, 'Close')
  await visible(`${stage} .sample-chat`, 'On it. I gave Cy the cover')
  await page.setViewportSize({ width: 390, height: 844 })
  await page.locator(`${stage} .sample-dock`).getByRole('button', { name: 'Talk to Ada' }).click()
  await visible(`${stage} .sample-chat`, 'On it. I gave Cy the cover')
  await noSideScroll(page, 'sample chat')
  for (const [tab, text] of [['Team', 'Fixing the order page'], ['Tasks', 'Working'], ['Library', 'What to do with returns'], [/^Today/, 'One thing needs you.']]) {
    await page.locator(`${stage} .sample-dock`).getByRole('button', { name: tab }).click()
    await visible(`${stage} .sample-main`, text)
    await noSideScroll(page, `sample ${tab}`)
  }
  await page.setViewportSize({ width: 1440, height: 900 })
  const faq = page.locator('#faq details').first()
  await faq.locator('summary').click()
  assert.equal(await faq.evaluate(element => element.open), true)
  await faq.locator('summary').click()
  assert.equal(await faq.evaluate(element => element.open), false)
  if (flags.ready) await visible('.closing .trust-strip', '46 downloads')
  const row = (kind, version, platform, country, count) => ({ day: '2026-12-24', kind, version, platform, country, count })
  await context.route('**/api/stats', route => route.fulfill({ json: { rows: [
    row('install', '0.9.0', 'linux-x86_64', 'MY', 5), row('update', '0.10.0', 'linux-x86_64', 'MY', 7),
    row('direct', '0.10.0', 'windows-x86_64', 'DE', 11),
    ...Array.from({ length: 9 }, (_, index) => row('update', `0.${index}.0`, 'linux-x86_64', 'MY', 1)),
  ], app: {
    totals: { installs: 40, used_month: 31, used_week: 19, had_run: 26, asked: 512, runs: 1840, runs_failed: 96, new_installs: 20, came_back: 9 },
    days: [{ day: '2026-12-23', installs: 30, used: 14 }, { day: '2026-12-24', installs: 33, used: 17 }],
    versions: [{ name: '0.10.0', installs: 38 }, { name: '0.0.9', installs: 2 }], platforms: [{ name: 'linux-x86_64', installs: 40 }],
    countries: [{ name: 'MY', installs: 40 }], tools: [{ name: 'claude_code', installs: 28 }],
    features: [{ name: 'routines', installs: 11 }], site: [{ name: 'get_started', count: 73 }],
  } } }))
  await page.goto(url + '/stats', { waitUntil: 'networkidle' })
  await visible('.app-stats', '45%')
  await visible('.app-stats', 'Claude Code')
  await visible('.stats-summary[aria-label=Totals]', '32')
  assert.ok(await page.locator('.stats-chart rect').count())
  const releases = page.locator('.stats-section', { has: page.getByRole('heading', { name: 'By release' }) })
  assert.deepEqual(await releases.locator('code').allTextContents(), Array.from({ length: 10 }, (_, index) => `v0.${10 - index}.0`))
  assert.equal(await page.getByLabel('Version').locator('option').count(), 11)
  await visible('.app-stats', 'v0.10.0')
  assert.equal(await page.locator('.app-stats').getByText('v0.0.9').count(), 0)
  await page.getByLabel('Version').selectOption('0.10.0')
  await visible('.stats-summary[aria-label=Totals]', '18')
  await page.getByLabel('Country').selectOption('MY')
  await visible('.stats-summary[aria-label=Totals]', '7')
  await page.getByLabel('Platform').selectOption('windows-x86_64')
  await visible('.stats-empty', 'No downloads match')
  await page.getByRole('button', { name: 'Clear filters' }).click()
  await visible('.stats-summary[aria-label=Totals]', '32')
  for (const width of [1280, 360]) {
    await page.setViewportSize({ width, height: 900 })
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `/stats overflows at ${width}`)
    if (shots) await page.screenshot({ path: join(shots, `stats-${width}.png`), fullPage: true })
  }
  await context.close()
}

async function checkInstallControls() {
  if (!flags.ready) return
  const linux = 'curl -fsSL https://zerohead.app/install.sh | sh'
  const windows = 'irm https://zerohead.app/install.ps1 | iex'
  for (const [platform, clientPlatform, expected] of [
    ['Windows', 'Windows', everywhere ? windows : linux],
    ['Macintosh', 'macOS', linux], ['Android', 'Android', linux], ['X11; Linux x86_64', 'Linux', linux],
  ]) {
    const { context, page } = await open('dark', { width: 360, height: 780 }, {
      permissions: ['clipboard-read', 'clipboard-write'],
      userAgent: `Mozilla/5.0 (${platform})`,
    })
    await context.addInitScript(clientPlatform => {
      Object.defineProperty(navigator, 'userAgentData', { value: { platform: clientPlatform } })
    }, clientPlatform)
    try {
      await page.goto(url + '/', { waitUntil: 'networkidle' })
      if (desktop) await page.locator('.closing .inner > .other-systems > summary').click()
      const leading = page.locator('.hero-install > .hero-code-block')
      assert.equal(await leading.locator('pre').textContent(), expected, platform)
      if (everywhere) {
        const fold = page.locator('.hero-install .other-systems')
        assert.equal(await fold.evaluate(details => details.open), false, platform)
        await fold.locator('summary').click()
        assert.equal(await fold.locator('pre').textContent(), expected === windows ? linux : windows)
        assert.ok(await page.locator('.trust-strip a[href="/install.ps1"]').isVisible())
      }
      assert.ok(await page.locator('.trust-strip a[href="/install.sh"]').isVisible())
      if (platform === 'Windows') {
        const copy = leading.getByRole('button', { name: /^Copy .*install command$/ })
        await copy.click()
        assert.equal(await page.evaluate(() => navigator.clipboard.readText()), expected)
        await leading.getByRole('button', { name: /^Copied / }).waitFor()
        await copy.waitFor({ timeout: 3000 })
      }
    } finally {
      await context.close()
    }
  }
}

// One button for the visitor's system before any of the page's own code runs, the others beside it,
// none on a phone, and all of them without JavaScript.
async function checkDownloads() {
  const all = ['windows', 'macos', 'linux-deb', 'linux-rpm', 'linux-appimage'].map(name => '/download/desktop/' + name)
  const shown = async (page, selector) => page.locator(selector).evaluateAll(links =>
    links.filter(link => link.getClientRects().length).map(link => link.getAttribute('href')))
  if (!desktop) {
    assert.equal((await fetch(url + '/system.js')).status, 404)
    return
  }
  const mac = 'Macintosh; Intel Mac OS X 10_15_7'
  for (const [name, agent, touch, lead] of [
    ['windows', 'Windows NT 10.0; Win64; x64', 0, all.slice(0, 1)], ['windows-touch', 'Windows NT 10.0; Win64; x64', 10, all.slice(0, 1)],
    ['macos', mac, 0, all.slice(1, 2)], ['linux', 'X11; Linux x86_64', 0, all.slice(2)],
    ['iphone', 'iPhone; CPU iPhone OS 18_0 like Mac OS X', 5, []], ['ipad', mac, 5, []], ['android', 'Linux; Android 15; Pixel 7', 5, []],
    ['chromeos', 'X11; CrOS x86_64 16000.0.0', 0, all], ['linux-arm', 'X11; Linux aarch64', 0, all], ['no-javascript', 'Windows NT 10.0', 0, all],
  ]) {
    const phone = !lead.length
    for (const [width, scheme] of [[1440, 'light'], [1440, 'dark'], [360, 'light'], [360, 'dark']]) {
      // Both themes for the two systems people see most, one for the rest.
      if (!['windows', 'macos'].includes(name) && scheme !== 'dark') continue
      const { context, page } = await open(scheme, { width, height: width === 360 ? 780 : 900 }, {
        userAgent: `Mozilla/5.0 (${agent})`, reducedMotion: 'reduce', javaScriptEnabled: name !== 'no-javascript',
      })
      await context.addInitScript(touch => {
        Object.defineProperty(navigator, 'userAgentData', { value: undefined })
        Object.defineProperty(navigator, 'maxTouchPoints', { value: touch })
      }, touch)
      try {
        for (const [path, where] of [['/', '.hero'], ['/', '.closing'], [INSTALL, '.article']]) {
          const label = `${name} ${width} ${scheme} ${path} ${where}`
          await page.goto(url + path, { waitUntil: 'networkidle' })
          assert.deepEqual(await shown(page, `${where} .download-lead a[href^="/download/"]`), phone && where === '.hero' ? ['/download/android'] : lead, label)
          assert.deepEqual(await shown(page, `${where} .download-others a`), phone || lead === all ? [] : all.filter(href => !lead.includes(href)), label)
          if (where !== '.article') {
            assert.equal(await page.locator(`${where} .download-steps:visible`).count(), where === '.hero' || phone ? 0 : lead === all ? 3 : 1, label)
          }
          if (name !== 'no-javascript') {
            await noSideScroll(page, label)
            await colours(page, label)
            if (where === '.hero') await clearOfHills(page, label)
          }
          const small = await page.locator(`${where} .download a`).evaluateAll(links => links.map(link => link.getBoundingClientRect())
            .filter(box => box.height && box.height < 44).length)
          if (width === 360) assert.equal(small, 0, `${label}: targets under 44 px`)
          if (shots) {
            const file = `${shots}/download-${name}-${where.slice(1)}-${width}-${scheme}.png`
            if (where === '.closing') await page.locator(where).screenshot({ path: file })
            else await page.screenshot({ path: file })
          }
        }
      } finally {
        await context.close()
      }
    }
  }
}

async function checkSearchStates() {
  const { context, page } = await open('light', { width: 1440, height: 900 }, { reducedMotion: 'reduce' })
  try {
    let requests = 0
    await page.route('**/search.json', route => {
      requests++
      return requests === 1 ? route.fulfill({ status: 200, body: 'unavailable' }) : route.continue()
    })
    await page.goto(url + '/docs/get-started/sign-in', { waitUntil: 'networkidle' })
    assert.equal(requests, 0)
    const opener = page.getByRole('button', { name: 'Search the docs', exact: true })
    await opener.click()
    await page.getByRole('button', { name: 'Try again' }).click()
    const input = page.getByPlaceholder('Search the docs')
    await input.fill('zzzznomatchingsectionzzzz')
    await page.getByText('No results found.').waitFor()
    await input.fill('save your recovery code')
    const section = page.locator('[role="option"][href="/docs/get-started/sign-in#save-your-recovery-code"]')
    await section.click()
    await page.waitForURL('**/sign-in#save-your-recovery-code')
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    await page.keyboard.press('Meta+k')
    await input.waitFor()
    assert.equal(requests, 2)
    await page.keyboard.press('Escape')
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    assert.equal(await opener.evaluate(button => document.activeElement === button), true)
  } finally {
    await context.close()
  }
}

// Nothing reaches Google before Allow, and a no takes the cookies away. The script is a stand-in.
async function checkAnalytics() {
  if (!analyticsId) {
    const { context, page } = await open('light')
    await page.goto(url + '/', { waitUntil: 'networkidle' })
    assert.equal(await page.locator('.cookies, .cookie-open').count(), 0)
    await context.close()
    return
  }
  const visit = async (extra = {}, viewport = { width: 1440, height: 900 }) => {
    const context = await browser.newContext({ colorScheme: 'light', viewport, reducedMotion: 'reduce', ...extra })
    const page = await context.newPage()
    const google = []
    const broken = []
    await context.route(address => new URL(address).origin !== origin, route => {
      google.push(route.request().url())
      return route.fulfill({ contentType: 'text/javascript', body: `document.cookie = '_ga=GA1.1.1.1; Path=/; Secure'; document.cookie = '_ga_TEST=1; Path=/; Secure'` })
    })
    await context.exposeFunction('__broken', text => broken.push(text))
    await context.addInitScript(() => document.addEventListener('securitypolicyviolation', event => window.__broken(event.blockedURI)))
    return { context, page, google, broken, ask: page.locator('.cookies'),
      names: async () => (await context.cookies()).map(cookie => cookie.name).sort(),
      sent: () => page.evaluate(() => (window.dataLayer ?? []).map(entry => [...entry])) }
  }

  for (const viewport of [{ width: 1440, height: 900 }, { width: 360, height: 780 }]) {
    for (const colorScheme of ['light', 'dark']) {
      const { context, page, google, broken, ask, names, sent } = await visit({ colorScheme }, viewport)
      const label = `cookies ${viewport.width} ${colorScheme}`
      await page.goto(url + '/', { waitUntil: 'networkidle' })
      await ask.waitFor()
      assert.equal(await page.evaluate(() => document.activeElement === document.body), true, 'the question took the focus')
      await colours(page, label)
      await noSideScroll(page, label)
      if (shots) await page.screenshot({ path: join(shots, `cookies-${viewport.width}-${colorScheme}.png`) })
      assert.deepEqual([google, await names(), await sent()], [[], [], []])
      await ask.getByRole('button', { name: 'No thanks' }).click()
      await page.reload({ waitUntil: 'networkidle' })
      assert.equal(await ask.count(), 0)
      assert.deepEqual([google, await names()], [[], []])

      await page.getByRole('button', { name: 'Cookie settings' }).click()
      assert.equal(await page.evaluate(() => document.activeElement?.id), 'cookies-title')
      await ask.getByRole('button', { name: 'Allow' }).click()
      await page.waitForFunction(() => document.cookie.includes('_ga_TEST'))
      assert.deepEqual(google, [`https://www.googletagmanager.com/gtag/js?id=${analyticsId}`])
      const config = (await sent()).find(([name]) => name === 'config')
      assert.equal(config[1], analyticsId)
      if (desktop) {
        await page.evaluate(() => addEventListener('click', event => event.preventDefault()))
        const presses = []
        page.on('request', request => { if (request.url() === url + '/api/count') presses.push(request.postData()) })
        await page.locator('.closing a[href="/download/desktop/windows"]').first().evaluate(link => link.click())
        assert.deepEqual((await sent()).at(-1), ['event', 'app_download', { file: 'windows' }])
        // Only a real press is counted as a download, not the script's above.
        const button = page.locator('.hero .download-lead a[href^="/download/"]:visible').first()
        const counted = page.waitForRequest(url + '/api/count')
        await button.click()
        await counted
        assert.deepEqual(presses, [JSON.stringify({ event: 'download', file: (await button.getAttribute('href')).split('/').at(-1) })])
      }
      await page.reload({ waitUntil: 'networkidle' })
      assert.equal(await ask.count(), 0)
      assert.equal(google.length, 2, 'a yes is remembered')
      await page.getByRole('button', { name: 'Cookie settings' }).click()
      await ask.getByRole('button', { name: 'No thanks' }).click()
      assert.deepEqual(await names(), [])
      await page.reload({ waitUntil: 'networkidle' })
      assert.equal(google.length, 2, 'a no is remembered')
      assert.deepEqual(broken, [])
      await context.close()
    }
  }

  // Under the site's own address, where Google sets the cookies for the whole domain.
  {
    const { context, page, ask, names } = await visit()
    const live = 'https://zerohead.app'
    await context.route(live + '/**', async route => route.fulfill({ response: await route.fetch({ url: route.request().url().replace(live, url) }) }))
    await context.route('https://www.googletagmanager.com/**', route => route.fulfill({ contentType: 'text/javascript',
      body: `for (const name of ['_ga', '_ga_TEST']) document.cookie = name + '=1; Path=/; Domain=zerohead.app'` }))
    await page.goto(live + '/', { waitUntil: 'networkidle' })
    await ask.getByRole('button', { name: 'Allow' }).click()
    await page.waitForFunction(() => document.cookie.includes('_ga_TEST'))
    await page.getByRole('button', { name: 'Cookie settings' }).click()
    await ask.getByRole('button', { name: 'No thanks' }).click()
    assert.deepEqual(await names(), [], 'a no left cookies of the whole domain')
    // Left over from before: the next visit takes them away.
    await context.addCookies([{ name: '_ga', value: '1', domain: '.zerohead.app', path: '/' }])
    await page.reload({ waitUntil: 'networkidle' })
    assert.deepEqual(await names(), [])
    await context.close()
  }

  const { context, page, google, ask } = await visit()
  await context.addInitScript(() => Object.defineProperty(navigator, 'globalPrivacyControl', { value: true }))
  await page.goto(url + '/', { waitUntil: 'networkidle' })
  assert.equal(await ask.count(), 0)
  await page.getByRole('button', { name: 'Cookie settings' }).click()
  await ask.getByText('Your browser asks sites not to track you').waitFor()
  assert.deepEqual(google, [])
  await context.close()
}

async function measureBundle() {
  const results = []
  for (const path of ['/', '/docs/using-zerohead/composio', '/changelog', '/404']) {
    const context = await browser.newContext()
    const page = await context.newPage()
    let requests = 0
    page.on('request', () => { requests++ })
    await page.goto(url + path, { waitUntil: 'networkidle' })
    const sizes = await page.evaluate(() => {
      const js = performance.getEntriesByType('resource').filter(entry => new URL(entry.name).pathname.endsWith('.js'))
      return {
        jsRequests: js.length,
        jsEncodedBodyBytes: js.reduce((total, entry) => total + entry.encodedBodySize, 0),
        jsTransferBytes: js.reduce((total, entry) => total + entry.transferSize, 0),
      }
    })
    results.push({ path, requests, ...sizes })
    await context.close()
  }
  if (shots) await writeFile(join(shots, 'browser-metrics.json'), JSON.stringify(results, null, 2) + '\n')
  console.table(results)
}
