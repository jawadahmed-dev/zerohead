// The /download/* Worker (worker/download.js) against a stand-in for the R2 bucket, in Node:
//   node --test scripts/download.test.mjs
// `pnpm preview` runs the real Worker in wrangler's local runtime with its own local bucket
// (README.md, "Downloads").
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import worker, { parseArchiveKey } from '../worker/download.js'

const files = {
  'latest/linux-x86_64': 'version=0.1.0\nfile=zerohead-0.1.0-linux-x86_64.tar.gz\nsha256=00\n',
  'releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz': '0123456789',
  'releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz.sha256': '00  zerohead-0.1.0-linux-x86_64.tar.gz\n',
  'releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz.signed': 'zerohead release\n',
  'releases/0.1.0/notes.json': '[{"version":"0.1.0","date":"2026-12-01","notes":"### Added\\n- Initial release."}]\n',
  'releases/0.1.0/notes.json.signed': 'zerohead release notes\n',
  'latest/macos-aarch64': 'version=0.1.0\nfile=zerohead-0.1.0-macos-aarch64.tar.gz\nsha256=00\n',
  'releases/0.1.0/zerohead-0.1.0-macos-aarch64.tar.gz': 'mac',
  'latest/windows-x86_64': 'version=0.1.0\nfile=zerohead-0.1.0-windows-x86_64.zip\nsha256=00\n',
  'releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip': 'PK',
  'releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip.sha256': '00  zerohead-0.1.0-windows-x86_64.zip\n',
  'releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip.signed': 'zerohead release\n',
  'latest/desktop-windows-x86_64': 'version=0.1.0\napp_version=0.7.0\nfile=zerohead-desktop-0.1.0-windows-x86_64-setup.exe\nsha256=00\n',
  'releases/0.1.0/zerohead-desktop-0.1.0-windows-x86_64-setup.exe': 'MZ',
  'releases/0.1.0/zerohead-desktop-0.1.0-windows-x86_64-setup.exe.signed': 'zerohead release\n',
  'releases/0.1.0/zerohead-desktop-0.1.0-windows-x86_64-setup.exe.sig': 'c2ln',
  'latest/desktop-windows-x86_64.json': '{"version":"0.7.0"}\n',
  'latest/desktop-linux-x86_64': 'version=0.1.0\napp_version=0.7.0\n' + ['deb', 'rpm', 'AppImage']
    .map(end => `file=zerohead-desktop-0.1.0-linux-x86_64.${end}\nsha256=00\n`).join(''),
  'releases/0.1.0/zerohead-desktop-0.1.0-linux-x86_64.deb': 'deb',
  'releases/0.1.0/zerohead-desktop-0.1.0-linux-x86_64.rpm': 'rpm',
  'releases/0.1.0/zerohead-desktop-0.1.0-linux-x86_64.AppImage': 'app',
  'latest/android': 'version=0.1.0\nfile=zerohead-android-0.1.0.apk\nsha256=00\n',
  'releases/0.1.0/zerohead-android-0.1.0.apk': 'PK'
}

// The parts of R2's API the Worker uses: head(), and get() with a Range header. Like the local R2
// of wrangler dev, a range it cannot use (two ranges, past the end, another unit) comes back as the
// whole file. `broken` makes every call throw, as a fault of the bucket would.
const bucket = {
  calls: [],
  broken: false,
  async head(key) {
    this.calls.push(['head', key])
    if (this.broken) throw new Error('bucket fault')
    return key in files ? meta(key) : null
  },
  async get(key, options = {}) {
    this.calls.push(['get', key])
    if (this.broken) throw new Error('bucket fault')
    if (!(key in files)) return null
    const bytes = new TextEncoder().encode(files[key])
    const whole = { ...meta(key), range: { offset: 0, length: bytes.length }, body: new Response(bytes).body }
    const header = options.range?.get('range')
    if (!header) return { ...meta(key), body: new Response(bytes).body }
    const m = header.match(/^bytes=(\d*)-(\d*)$/)
    if (!m) return whole
    const [, a, b] = m
    const range = a === '' ? { suffix: Number(b) } : { offset: Number(a), length: (b === '' ? bytes.length - 1 : Number(b)) - Number(a) + 1 }
    if (range.offset >= bytes.length) return whole
    const start = range.suffix ? bytes.length - range.suffix : range.offset
    const end = range.suffix ? bytes.length : start + range.length
    return { ...meta(key), range, body: new Response(bytes.slice(start, end)).body }
  }
}
function meta(key) {
  return { size: new TextEncoder().encode(files[key]).length, httpEtag: '"e"', uploaded: new Date(0) }
}
const assets = { fetch: () => new Response('static file') }
const env = { DOWNLOADS: bucket, ASSETS: assets }
const get = (path, init) => worker.fetch(new Request(`https://zerohead.app${path}`, init), env)

test('a release file: its bytes, its type, its length, a long cache', async () => {
  const res = await get('/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz')
  assert.equal(res.status, 200)
  assert.equal(res.headers.get('content-type'), 'application/gzip')
  assert.equal(res.headers.get('content-length'), '10')
  assert.equal(res.headers.get('cache-control'), 'public, max-age=31536000, immutable')
  assert.equal(await res.text(), '0123456789')
  const sum = await get('/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz.sha256')
  assert.equal(sum.headers.get('content-type'), 'text/plain; charset=utf-8')
  const signed = await get('/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz.signed')
  assert.equal(signed.headers.get('content-type'), 'text/plain; charset=utf-8')
  const notes = await get('/download/releases/0.1.0/notes.json')
  assert.equal(notes.status, 200)
  assert.equal(notes.headers.get('content-type'), 'application/json; charset=utf-8')
  assert.equal(notes.headers.get('cache-control'), 'public, max-age=31536000, immutable')
  const notesSigned = await get('/download/releases/0.1.0/notes.json.signed')
  assert.equal(notesSigned.status, 200)
  assert.equal(notesSigned.headers.get('content-type'), 'text/plain; charset=utf-8')
  assert.equal(notesSigned.headers.get('cache-control'), 'public, max-age=31536000, immutable')
})

test('latest: plain text, a short cache', async () => {
  const res = await get('/download/latest/linux-x86_64')
  assert.equal(res.status, 200)
  assert.equal(res.headers.get('content-type'), 'text/plain; charset=utf-8')
  assert.equal(res.headers.get('cache-control'), 'public, max-age=300')
  assert.match(await res.text(), /^version=0\.1\.0$/m)
})

test('macOS and Windows: latest/ as text, the .tar.gz and the .zip as what they are', async () => {
  for (const platform of ['macos-aarch64', 'windows-x86_64']) {
    const res = await get(`/download/latest/${platform}`)
    assert.equal(res.status, 200)
    assert.equal(res.headers.get('content-type'), 'text/plain; charset=utf-8')
    assert.equal(res.headers.get('cache-control'), 'public, max-age=300')
  }
  const mac = await get('/download/releases/0.1.0/zerohead-0.1.0-macos-aarch64.tar.gz')
  assert.equal(mac.headers.get('content-type'), 'application/gzip')
  const zip = await get('/download/releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip')
  assert.equal(zip.status, 200)
  assert.equal(zip.headers.get('content-type'), 'application/zip')
  assert.equal(zip.headers.get('cache-control'), 'public, max-age=31536000, immutable')
  assert.equal(await zip.text(), 'PK')
  for (const end of ['.sha256', '.signed']) {
    const res = await get(`/download/releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip${end}`)
    assert.equal(res.headers.get('content-type'), 'text/plain; charset=utf-8')
  }
})

test('HEAD: the headers without a body', async () => {
  const res = await get('/download/latest/linux-x86_64', { method: 'HEAD' })
  assert.equal(res.status, 200)
  assert.equal(res.headers.get('content-length'), String(files['latest/linux-x86_64'].length))
  assert.equal(await res.text(), '')
})

test('a range: 206 with Content-Range', async () => {
  const path = '/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz'
  let res = await get(path, { headers: { range: 'bytes=2-5' } })
  assert.equal(res.status, 206)
  assert.equal(res.headers.get('content-range'), 'bytes 2-5/10')
  assert.equal(res.headers.get('content-length'), '4')
  assert.equal(await res.text(), '2345')
  res = await get(path, { headers: { range: 'bytes=-3' } })
  assert.equal(res.headers.get('content-range'), 'bytes 7-9/10')
  assert.equal(await res.text(), '789')
  // The rest of a download that was cut off, as the desktop app's updater asks for it.
  res = await get(path, { headers: { range: 'bytes=4-' } })
  assert.equal(res.status, 206)
  assert.equal(res.headers.get('content-range'), 'bytes 4-9/10')
  assert.equal(await res.text(), '456789')
  // What the local R2 does with a range it cannot use: the whole file, so a plain 200.
  for (const range of ['bytes=50-', 'bytes=0-1,4-5', 'lines=1-2']) {
    res = await get(path, { headers: { range } })
    assert.equal(res.status, 200, range)
    assert.equal(res.headers.get('content-range'), null, range)
    assert.equal(await res.text(), '0123456789', range)
  }
})

test('a fault of the bucket: 416 for a range, 502 for anything else', async () => {
  bucket.broken = true
  try {
    const path = '/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz'
    assert.equal((await get(path, { headers: { range: 'bytes=2-5' } })).status, 416)
    assert.equal((await get(path)).status, 502)
    assert.equal((await get(path, { method: 'HEAD' })).status, 502)
  } finally {
    bucket.broken = false
  }
})

test('missing files and odd keys: 404', async () => {
  for (const path of ['/download/', '/download/latest/', '/download/latest/macos', '/download/%E0%A4%A', '/download/latest//linux-x86_64', '/download/latest/%2F/x', '/download/latest/%2E%2E%2Fx']) {
    const res = await get(path)
    assert.equal(res.status, 404, path)
    assert.equal(res.headers.get('cache-control'), 'no-store', path)
  }
})

test('only GET and HEAD', async () => {
  for (const method of ['POST', 'PUT', 'DELETE', 'PATCH']) {
    const res = await get('/download/latest/linux-x86_64', { method })
    assert.equal(res.status, 405, method)
    assert.equal(res.headers.get('allow'), 'GET, HEAD')
  }
  assert.ok(!bucket.calls.some(([verb]) => verb !== 'get' && verb !== 'head'))
})

test('anything else is left to the static files', async () => {
  const res = await get('/docs')
  assert.equal(await res.text(), 'static file')
})

function makeFakeDb() {
  const rows = new Map()
  const db = {
    rows,
    broken: false,
    prepare(sql) {
      let args = []
      const check = () => { if (db.broken) throw new Error('db fault') }
      return {
        bind(...values) { args = values; return this },
        async run() {
          check()
          const [day, kind, version, platform, country] = args
          const k = args.join('|')
          const row = rows.get(k) ?? { day, kind, version, platform, country, count: 0 }
          row.count += 1
          rows.set(k, row)
        },
        async first() { check(); return { total: [...rows.values()].reduce((sum, row) => sum + row.count, 0) } },
        async all() { check(); assert.match(sql, /^SELECT day, kind/); return { results: [...rows.values()] } }
      }
    }
  }
  return db
}

function reqWithCf(path, init = {}, cf = {}) {
  const req = new Request(`https://zerohead.app${path}`, init)
  Object.defineProperty(req, 'cf', { value: cf })
  return req
}

const ARCHIVE = '/download/releases/0.1.0/zerohead-0.1.0-linux-x86_64.tar.gz'

test('counts installers and the updater, and nothing else that asks for a file', async () => {
  const db = makeFakeDb()
  const statsEnv = { ...env, STATS_DB: db }
  const pending = []
  const ask = (path, headers = {}, init = {}) =>
    worker.fetch(reqWithCf(path, { ...init, headers }, { country: 'MY' }), statsEnv, { waitUntil: p => pending.push(p) })
  const firefox = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:161.0) Gecko/20100101 Firefox/161.0'

  await ask(ARCHIVE, { 'user-agent': 'zerohead-install' })
  await ask(ARCHIVE, { 'user-agent': 'zerohead' })
  await ask(ARCHIVE, { 'user-agent': 'zerohead/0.1.0' })
  await ask('/download/releases/0.1.0/zerohead-0.1.0-windows-x86_64.zip', { 'user-agent': firefox, range: 'bytes=0-1', 'sec-fetch-mode': 'navigate', 'sec-fetch-site': 'none' })

  for (const agent of ['', 'curl/8.18.0', 'python-requests/2.32.5', 'facebookexternalhit/1.1',
    'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko); compatible; ChatGPT-User/1.0; +https://openai.com/bot']) {
    await ask(ARCHIVE, { 'user-agent': agent })
  }
  const installer = { 'user-agent': 'zerohead-install' }
  await ask(ARCHIVE, installer, { method: 'HEAD' })
  await ask(ARCHIVE + '.sha256', installer)
  await ask(ARCHIVE + '.signed', installer)
  await ask('/download/latest/linux-x86_64', installer)
  await ask(ARCHIVE, { ...installer, range: 'bytes=2-5' })
  await ask(ARCHIVE, { ...installer, 'x-zerohead-check': '1' })
  await Promise.all(pending)

  assert.deepEqual([...db.rows.values()].map(({ kind, platform, count }) => [kind, platform, count]), [
    ['install', 'linux-x86_64', 1], ['update', 'linux-x86_64', 2],
  ])
  const res = await worker.fetch(new Request('https://zerohead.app/api/downloads'), statsEnv)
  assert.equal(res.headers.get('cache-control'), 'public, max-age=300')
  assert.deepEqual(await res.json(), { total: 3 })
})

test('desktop: a short way to the newest file of each kind, and 404 before the first release', async () => {
  const release = '/download/releases/0.1.0/zerohead-desktop-0.1.0-'
  for (const [name, file] of [['windows', 'windows-x86_64-setup.exe'], ['linux-deb', 'linux-x86_64.deb'],
    ['linux-rpm', 'linux-x86_64.rpm'], ['linux-appimage', 'linux-x86_64.AppImage']]) {
    for (const method of ['GET', 'HEAD']) {
      const res = await get(`/download/desktop/${name}`, { method, redirect: 'manual' })
      assert.equal(res.status, 302)
      assert.equal(res.headers.get('location'), release + file)
      assert.equal(res.headers.get('cache-control'), 'public, max-age=300')
    }
    assert.equal((await get(release + file)).status, 200)
  }
  // No Mac app is published here.
  for (const name of ['macos', 'linux', 'windows/x', 'toString', '']) {
    const res = await get(`/download/desktop/${name}`)
    assert.equal(res.status, 404, name)
    assert.equal(res.headers.get('cache-control'), 'no-store')
  }
  assert.equal((await get('/download/desktop/windows', { method: 'POST' })).status, 405)
  bucket.broken = true
  try {
    assert.equal((await get('/download/desktop/windows')).status, 502)
  } finally {
    bucket.broken = false
  }
})

test('android: the newest app, its type and its count', async () => {
  const res = await get('/download/android', { redirect: 'manual' })
  assert.equal(res.status, 302)
  assert.equal(res.headers.get('location'), '/download/releases/0.1.0/zerohead-android-0.1.0.apk')
  assert.equal((await get(res.headers.get('location'))).headers.get('content-type'), 'application/vnd.android.package-archive')
  assert.deepEqual(parseArchiveKey('releases/0.1.0/zerohead-android-0.1.0.apk'), { version: '0.1.0', platform: 'android' })
  assert.equal(parseArchiveKey('releases/0.1.0/zerohead-android-0.2.0.apk'), null)
  assert.equal((await get('/download/android/other')).status, 404)
})

test('desktop: the files as what they are', async () => {
  const type = async path => (await get(`/download/${path}`)).headers.get('content-type')
  assert.equal(await type('releases/0.1.0/zerohead-desktop-0.1.0-windows-x86_64-setup.exe'), 'application/vnd.microsoft.portable-executable')
  assert.equal(await type('releases/0.1.0/zerohead-desktop-0.1.0-linux-x86_64.deb'), 'application/vnd.debian.binary-package')
  assert.equal(await type('releases/0.1.0/zerohead-desktop-0.1.0-windows-x86_64-setup.exe.sig'), 'text/plain; charset=utf-8')
  assert.equal(await type('latest/desktop-linux-x86_64'), 'text/plain; charset=utf-8')
  const update = await get('/download/latest/desktop-windows-x86_64.json')
  assert.equal(update.headers.get('content-type'), 'application/json; charset=utf-8')
  assert.equal(update.headers.get('cache-control'), 'no-cache')
})

test('desktop: downloads are counted as platforms of their own', async () => {
  const db = makeFakeDb()
  const pending = []
  const ask = (path, agent, from = 'cross-site', more = {}) => worker.fetch(reqWithCf(path, { headers: { 'user-agent': agent, 'sec-fetch-mode': 'navigate', 'sec-fetch-site': from, ...more }, redirect: 'manual' }, { country: 'MY' }),
    { ...env, STATS_DB: db }, { waitUntil: p => pending.push(p) })
  const firefox = 'Mozilla/5.0 (X11; Linux x86_64; rv:161.0) Gecko/20100101 Firefox/161.0'
  const release = '/download/releases/0.1.0/zerohead-desktop-0.1.0-'
  // A browser that asks for files is counted by its press alone (the next test).
  await ask('/download/desktop/linux-deb', firefox, 'same-origin')
  await ask(release + 'linux-x86_64.deb', firefox, 'same-origin')
  await ask(release + 'linux-x86_64.rpm', firefox)
  await ask(release + 'linux-x86_64.AppImage', 'tauri-plugin-updater/2.9.0')
  // The app's own updater, whose line was cut twice. That is one download.
  await ask(release + 'linux-x86_64.AppImage', 'zerohead')
  assert.equal((await ask(release + 'linux-x86_64.AppImage', 'zerohead', 'cross-site', { range: 'bytes=1-' })).status, 206)
  assert.equal((await ask(release + 'linux-x86_64.AppImage', 'zerohead', 'cross-site', { range: 'bytes=2-' })).status, 206)
  await ask('/download/latest/desktop-windows-x86_64.json', 'tauri-plugin-updater/2.9.0')
  await ask(release + 'windows-x86_64-setup.exe.signed', firefox)
  await ask(release + 'windows-x86_64-setup.exe.sig', firefox)
  await ask(ARCHIVE, firefox)
  await Promise.all(pending)
  assert.deepEqual([...db.rows.values()].map(({ kind, version, platform, count }) => [kind, version, platform, count]), [
    ['update', '0.1.0', 'desktop-linux-x86_64-appimage', 2],
  ])
  assert.deepEqual(parseArchiveKey('releases/0.1.0/zerohead-desktop-0.1.0-macos-aarch64.dmg'), { version: '0.1.0', platform: 'desktop-macos-aarch64' })
  assert.deepEqual(parseArchiveKey('releases/0.1.0/zerohead-desktop-0.1.0-macos-aarch64.app.tar.gz'), { version: '0.1.0', platform: 'desktop-macos-aarch64' })
})

test('a press on a download button is one direct download of the newest file', async () => {
  const db = makeFakeDb()
  const linux = 'Mozilla/5.0 (X11; Linux x86_64; rv:161.0) Gecko/20100101 Firefox/161.0'
  const windows = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36'
  const iphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1'
  const press = async (file, agent, from = 'same-origin') => (await worker.fetch(reqWithCf('/api/count', {
    method: 'POST', headers: { 'user-agent': agent, 'sec-fetch-site': from }, body: JSON.stringify({ event: 'download', file })
  }, { country: 'MY' }), { ...env, STATS_DB: db })).status

  assert.equal(await press('linux-deb', linux), 204)
  assert.equal(await press('windows', windows), 204)
  assert.equal(await press('windows', windows), 204)
  // Another system, a crawler that says so, and no Mac app published here: nothing to count.
  for (const [file, agent] of [['linux-deb', windows], ['android', iphone], ['windows', `${windows} (compatible; meta-externalagent/1.1)`], ['macos', windows]]) {
    assert.equal(await press(file, agent), 204, file)
  }
  assert.equal(await press('windows', windows, 'cross-site'), 403)
  for (const file of ['linux', 'toString', '', undefined, 7]) assert.equal(await press(file, windows), 400, String(file))
  bucket.broken = true
  try {
    assert.equal(await press('windows', windows), 204)
  } finally {
    bucket.broken = false
  }
  assert.deepEqual([...db.rows.values()].map(({ kind, version, platform, country, count }) => [kind, version, platform, country, count]), [
    ['direct', '0.1.0', 'desktop-linux-x86_64-deb', 'MY', 1], ['direct', '0.1.0', 'desktop-windows-x86_64', 'MY', 2],
  ])
})

test('the installers say who they are', async () => {
  const sh = await readFile(new URL('../public/install.sh', import.meta.url), 'utf8')
  const fetches = sh.split('\n').filter(line => /^\s+(curl|wget) .*"\$2" "\$1"/.test(line))
  assert.equal(fetches.length, 4)
  for (const line of fetches) assert.match(line, / -[AU] zerohead-install /)
  assert.match(await readFile(new URL('../public/install.ps1', import.meta.url), 'utf8'), /UserAgent = 'zerohead-install'/)
})

test('/api/downloads: no number without a database or on a fault, 405 on POST', async () => {
  const broken = makeFakeDb()
  broken.broken = true
  for (const STATS_DB of [undefined, broken]) {
    const res = await worker.fetch(new Request('https://zerohead.app/api/downloads'), { ...env, STATS_DB })
    assert.equal(res.headers.get('cache-control'), 'no-store')
    assert.deepEqual(await res.json(), { total: 0 })
  }
  assert.equal((await get('/api/downloads', { method: 'POST' })).status, 405)
})

test('/api/stats: only with a valid token of Cloudflare Access', async t => {
  const team = 'https://team.example'
  const pair = () => crypto.subtle.generateKey(
    { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify'])
  const [ours, other] = await Promise.all([pair(), pair()])
  const jwk = { ...await crypto.subtle.exportKey('jwk', ours.publicKey), kid: 'k1' }
  t.mock.method(globalThis, 'fetch', async url => {
    assert.equal(url, team + '/cdn-cgi/access/certs')
    return Response.json({ keys: [jwk] })
  })
  const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url')
  const now = Math.floor(Date.now() / 1000)
  const token = async (claims = {}, key = ours.privateKey, head = {}) => {
    const data = `${encode({ alg: 'RS256', kid: 'k1', ...head })}.${encode({ iss: team, aud: ['app'], exp: now + 60, nbf: now, ...claims })}`
    return `${data}.${Buffer.from(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(data))).toString('base64url')}`
  }
  const db = makeFakeDb()
  // The app's sums have their own test (telemetry.test.mjs).
  db.batch = async list => list.map(() => ({ results: [] }))
  const statsEnv = { ...env, STATS_DB: db, ACCESS_TEAM: team, ACCESS_AUD: 'app' }
  const ask = (jwt, e = statsEnv) => worker.fetch(new Request('https://zerohead.app/api/stats',
    { headers: jwt ? { 'cf-access-jwt-assertion': jwt } : {} }), e)

  const good = await token()
  for (const [name, jwt, e] of [
    ['none', ''], ['garbage', 'a.b.c'], ['another key', await token({}, other.privateKey)],
    ['expired', await token({ exp: now - 1 })], ['no expiry', await token({ exp: undefined })],
    ['another app', await token({ aud: ['else'] })], ['another team', await token({ iss: 'https://else.example' })],
    ['no algorithm', await token({}, ours.privateKey, { alg: 'none' })], ['unknown key id', await token({}, ours.privateKey, { kid: 'k2' })],
    ['not configured', good, { ...env, STATS_DB: db }],
  ]) assert.equal((await ask(jwt, e)).status, 403, name)

  const res = await ask(good)
  assert.equal(res.status, 200)
  assert.equal(res.headers.get('cache-control'), 'private, no-store')
  assert.deepEqual((await res.json()).rows, [])
  db.broken = true
  assert.equal((await ask(good)).status, 502)
})
