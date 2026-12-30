// Run with the two server binaries in branch-tests.yml. Keep the origin and browser storage
// across the restart. Do not make the browser update or unregister its worker by hand.
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { mkdtemp, rm } from 'node:fs/promises'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { chromium, request } from 'playwright'

const [, , old, next] = process.argv
assert(old && next)
const listener = createServer().listen(0, '127.0.0.1')
await once(listener, 'listening')
const { port } = listener.address()
listener.close()
await once(listener, 'close')
assert(![4747, 47932].includes(port))
const origin = `http://127.0.0.1:${port}`
const home = await mkdtemp(join(tmpdir(), 'zerohead-tabs-'))
const browser = await chromium.launch({ channel: 'chromium' })
const http = await request.newContext({ baseURL: origin })
let server

async function start (binary) {
  server = spawn(resolve(binary), ['--home', home, '--port', String(port), 'serve', '--no-pairing-code'], {
    cwd: home, stdio: 'ignore', env: { ...process.env, ZEROHEAD_CONNECT_URL: 'http://127.0.0.1:9' }
  })
  const deadline = Date.now() + 30_000
  while (server.exitCode === null && Date.now() < deadline) {
    const health = await http.get('/api/health', { timeout: 1000 }).catch(() => null)
    if (health?.ok()) return (await health.json()).version
    await delay(100)
  }
  throw new Error('Server did not start')
}

async function stop () {
  if (server && server.exitCode === null && !server.signalCode) {
    const ended = once(server, 'exit')
    server.kill()
    await ended
  }
}

async function cached () {
  const context = await browser.newContext()
  const page = await context.newPage()
  const session = await context.newCDPSession(page)
  session.on('ServiceWorker.workerVersionUpdated', ({ versions }) => {
    for (const worker of versions) console.log(worker.versionId, worker.status, worker.runningStatus, worker.controlledClients?.length)
  })
  session.on('ServiceWorker.workerErrorReported', ({ errorMessage }) => console.log(errorMessage))
  await session.send('ServiceWorker.enable')
  await page.goto(origin)
  await page.waitForFunction(async () => Boolean((await navigator.serviceWorker.getRegistration())?.active))
  await page.evaluate(() => navigator.serviceWorker.ready.then(() => localStorage.setItem('draft-test', 'keep')))
  // A genuine second visit, with no extra reload or simulated offline mode.
  const cached = await page.goto(`${origin}/tasks`)
  assert(cached.ok() && cached.fromServiceWorker())
  assert(await page.evaluate(async () => Boolean(await caches.match('/index.html', { ignoreSearch: true }))))
  await page.waitForFunction(async () => {
    const r = await navigator.serviceWorker.getRegistration()
    return navigator.serviceWorker.controller && r?.active && !r.waiting && !r.installing
  })
  await page.evaluate(async () => { await (await navigator.serviceWorker.ready).update() })
  return page
}

async function retired (page, where) {
  const title = page.getByRole('heading', { name: 'zerohead has a new app', exact: true })
  try {
    await title.waitFor({ timeout: 30_000 })
  } catch (error) {
    console.log(where, await page.evaluate(async () => ({
      title: document.title, path: location.pathname, caches: await caches.keys(),
      control: navigator.serviceWorker.controller?.state,
      registrations: (await navigator.serviceWorker.getRegistrations()).map(r => [r.active?.state, r.waiting?.state, r.installing?.state])
    })))
    throw error
  }
  assert.equal(await page.getByRole('link', { name: 'Download zerohead' }).getAttribute('href'), 'https://zerohead.app/docs/get-started/install')
  await page.waitForFunction(async () => !(await caches.keys()).length)
  assert.equal(await page.evaluate(() => localStorage.getItem('draft-test')), 'keep')
  console.log(`PASS ${where}: download page, cache cleared, draft kept`)
}

try {
  assert.equal(await start(old), '0.41.0')
  const open = await cached()
  const closed = await cached()
  const context = closed.context()
  await closed.close()
  await stop()
  await start(next)
  assert.match(await (await http.get('/sw.js')).text(), /skipWaiting/)
  const reopened = await context.newPage()
  await reopened.goto(origin, { waitUntil: 'commit' })
  await open.reload({ waitUntil: 'commit' })
  await Promise.all([retired(open, 'open tab after one reload'), retired(reopened, 'reopened tab')])
} finally {
  await browser.close()
  await http.dispose()
  await stop()
  await rm(home, { recursive: true, force: true })
}
