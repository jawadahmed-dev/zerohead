// The website's only Worker code. It answers:
//   - https://zerohead.app/download/<key> from the R2 bucket zerohead-downloads (the DOWNLOADS
//     binding in wrangler.jsonc), where the release workflow puts zerohead's releases
//     (.github/workflows/release.yml):
//       releases/<version>/<file>   never changes, cached for a year
//       latest/<platform>           names the latest release, cached for 5 minutes (linux-x86_64,
//                                   macos-aarch64, windows-x86_64; the archive is a .zip on Windows).
//                                   latest/desktop-<system> names the desktop app's files, and
//                                   latest/desktop-<system>.json is revalidated for the 0.41.0 updater
//   - https://zerohead.app/download/desktop/<windows|macos|linux-deb|linux-rpm|linux-appimage>: a
//     redirect to the newest file of the desktop app, cached for 5 minutes, or 404 before there is one.
//   - https://zerohead.app/download/android: the same for the Android app (latest/android).
//   - https://zerohead.app/api/downloads: the total number of downloads, public.
//   - https://zerohead.app/api/stats: the daily counts by version, platform and country, for the
//     owner. Cloudflare Access asks for a sign-in on /stats and /api/stats, and this Worker checks
//     Access's signed token again, so nothing is answered without it.
//   - https://zerohead.app/api/telemetry and /api/count: usage statistics (telemetry.js). A press on
//     a download button comes to /api/count too, and is counted here as a direct download.
// All of them use the D1 database zerohead-site-stats (STATS_DB), which has no IP addresses or
// cookies. Its only ID is the random one of an install that sends usage statistics.
//
// Only these addresses are routed to this Worker (assets.run_worker_first in wrangler.jsonc);
// anything else that reaches it is passed to the static files.
// Only GET and HEAD; a single range is honoured on /download/*.

import { appStats, handleCount, handleTelemetry } from './telemetry.js'

const YEAR = 'public, max-age=31536000, immutable'
const SHORT = 'public, max-age=300'
const ARCHIVE_KEY = /^releases\/([^/]+)\/zerohead-\1-([a-z0-9_-]+)\.(?:tar\.gz|zip)$/
const DESKTOP_KEY = /^releases\/([^/]+)\/zerohead-desktop-\1-([a-z0-9_-]+?)(?:-setup\.exe|\.dmg|\.app\.tar\.gz|\.(deb|rpm|AppImage))$/
const ANDROID_KEY = /^releases\/([^/]+)\/zerohead-android-\1\.apk$/
// What a person asks for, the latest/ file that names it, and how its name ends.
const DESKTOP = {
  windows: ['latest/desktop-windows-x86_64', '-setup.exe'],
  macos: ['latest/desktop-macos-aarch64', '.dmg'],
  'linux-deb': ['latest/desktop-linux-x86_64', '.deb'],
  'linux-rpm': ['latest/desktop-linux-x86_64', '.rpm'],
  'linux-appimage': ['latest/desktop-linux-x86_64', '.AppImage']
}
const ANDROID = ['latest/android', '.apk']

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url)
    if (url.pathname === '/api/downloads') return handleTotal(request, env)
    if (url.pathname === '/api/stats') return handleStats(request, env)
    if (url.pathname === '/api/telemetry') return handleTelemetry(request, env, normalizeCountry(request.cf?.country))
    if (url.pathname === '/api/count') return handleCount(request, env, normalizeCountry(request.cf?.country), file => countDirect(file, request, env))
    if (!url.pathname.startsWith('/download/')) return env.ASSETS.fetch(request)
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return text(405, 'Only GET and HEAD.\n', { allow: 'GET, HEAD' })
    }
    let key
    try {
      key = decodeURIComponent(url.pathname.slice('/download/'.length))
    } catch {
      return notFound()
    }
    if (!key || key.split('/').some(part => part === '' || part === '.' || part === '..')) return notFound()

    if (key === 'android') return newest(key, env)
    if (key.startsWith('desktop/')) {
      const name = key.slice('desktop/'.length)
      return Object.hasOwn(DESKTOP, name) ? newest(name, env) : notFound()
    }

    const ranged = request.method === 'GET' && request.headers.has('range')
    let object
    try {
      object = request.method === 'HEAD'
        ? await env.DOWNLOADS.head(key)
        : await env.DOWNLOADS.get(key, ranged ? { range: request.headers } : {})
    } catch {
      // A range R2 refuses; any other failure of the bucket is not the visitor's.
      if (ranged) return text(416, 'That range is not in the file.\n')
      return text(502, 'The downloads cannot be read right now. Try again later.\n')
    }
    if (!object) return notFound()

    const headers = new Headers({
      'content-type': contentType(key),
      // The installed app checks once when its server changes. It needs that release immediately.
      'cache-control': key.startsWith('latest/desktop-') && key.endsWith('.json') ? 'no-cache' : key.startsWith('latest/') ? SHORT : YEAR,
      'accept-ranges': 'bytes',
      'x-content-type-options': 'nosniff',
      etag: object.httpEtag,
      'last-modified': object.uploaded.toUTCString()
    })
    let status = 200
    let length = object.size
    // R2 answers a range it cannot use (two ranges, past the end, another unit) with the whole
    // file: that is a plain 200.
    const [start, bytes] = ranged && object.range ? span(object.range, object.size) : [0, object.size]
    if (start !== 0 || bytes !== object.size) {
      status = 206
      length = bytes
      headers.set('content-range', `bytes ${start}-${start + bytes - 1}/${object.size}`)
    }
    headers.set('content-length', String(length))

    // Count full downloads (or a ranged request starting at byte 0), ignoring checksums, signatures
    // and mid-file resume chunks. A browser is counted by its press on the site's button instead.
    if (status === 200 || (status === 206 && start === 0)) {
      const parsed = parseArchiveKey(key)
      const kind = classifyKind(request.headers.get('user-agent'))
      if (parsed && kind) count(request, env, ctx, kind, parsed)
    }

    return new Response(request.method === 'HEAD' ? null : object.body, { status, headers })
  }
}

// The desktop app is counted as platforms of its own, desktop-windows-x86_64 and so on, with the
// package at the end on Linux.
export function parseArchiveKey(key) {
  const m = ARCHIVE_KEY.exec(key)
  if (m) return { version: m[1], platform: m[2] }
  const a = ANDROID_KEY.exec(key)
  if (a) return { version: a[1], platform: 'android' }
  const d = DESKTOP_KEY.exec(key)
  if (!d) return null
  return { version: d[1], platform: `desktop-${d[2]}${d[3] ? `-${d[3].toLowerCase()}` : ''}` }
}

// The key of the newest file a button stands for, or null before there is one. Throws when the
// bucket cannot be read or names no such file.
async function newestKey(name, env) {
  const [app, [latest, end]] = name === 'android' ? ['zerohead-android', ANDROID] : ['zerohead-desktop', DESKTOP[name]]
  const object = await env.DOWNLOADS.get(latest)
  if (!object) return null
  const names = await new Response(object.body).text()
  const version = /^version=(\d+\.\d+\.\d+)$/m.exec(names)?.[1]
  const file = [...names.matchAll(/^file=(.+)$/gm)].map(m => m[1])
    .find(file => file.startsWith(`${app}-${version}`) && file.endsWith(end))
  if (!version || !file) throw new Error(`${latest} names no ${end}`)
  return `releases/${version}/${file}`
}

async function newest(name, env) {
  try {
    const key = await newestKey(name, env)
    return key ? text(302, '', { location: `/download/${key}`, 'cache-control': SHORT }) : notFound()
  } catch {
    return text(502, 'The downloads cannot be read right now. Try again later.\n')
  }
}

// A person pressed the site's button for this file. False when there is no such button.
async function countDirect(name, request, env) {
  if (name !== 'android' && !(typeof name === 'string' && Object.hasOwn(DESKTOP, name))) return false
  const key = await newestKey(name, env)
  const parsed = key && parseArchiveKey(key)
  if (parsed && isPerson(request, parsed.platform)) await count(request, env, null, 'direct', parsed)
  return true
}

// install.sh and install.ps1 send "zerohead-install", the updater "zerohead", and the desktop app's
// updater the name of Tauri's plugin. A plain curl or script is a release check or a crawler, so it
// counts as nothing.
export function classifyKind(userAgent) {
  const agent = (userAgent || '').toLowerCase()
  if (agent.startsWith('zerohead-install')) return 'install'
  if (/^(?:zerohead|tauri-plugin-updater)(?:\/|$)/.test(agent)) return 'update'
  return null
}

// Whether a press comes from a person's browser that runs on the system the file is for. Crawlers
// that call themselves browsers follow every download link, so a request for a file proves nothing:
// only a press that the page saw (components/PressCounter.tsx) gets this far.
export function isPerson(request, platform) {
  const agent = (request.headers.get('user-agent') || '').toLowerCase()
  if (!agent.startsWith('mozilla/')) return false
  if (/compatible|bot|crawl|spider|chatgpt|externalhit|preview|headless|powershell/.test(agent)) return false
  if (platform === 'android') return agent.includes('android')
  if (platform.includes('windows')) return agent.includes('windows nt')
  if (platform.includes('macos')) return agent.includes('macintosh')
  return agent.includes('linux') && !agent.includes('android')
}

function count(request, env, ctx, kind, { version, platform }) {
  if (!env.STATS_DB || request.method === 'HEAD' || request.headers.has('x-zerohead-check')) return
  const day = new Date().toISOString().slice(0, 10)
  const country = normalizeCountry(request.cf?.country)
  const write = recordDownload(env.STATS_DB, { day, kind, version, platform, country }).catch(() => {})
  if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(write)
  return write
}

function normalizeCountry(raw) {
  if (typeof raw !== 'string') return 'XX'
  const code = raw.trim().toUpperCase()
  return /^[A-Z]{2}$/.test(code) ? code : 'XX'
}

async function recordDownload(db, { day, kind, version, platform, country }) {
  await db
    .prepare(
      `INSERT INTO download_daily (day, kind, version, platform, country, count)
       VALUES (?1, ?2, ?3, ?4, ?5, 1)
       ON CONFLICT (day, kind, version, platform, country)
       DO UPDATE SET count = count + 1`
    )
    .bind(day, kind, version, platform, country)
    .run()
}

async function handleTotal(request, env) {
  const headOnly = request.method === 'HEAD'
  if (request.method !== 'GET' && !headOnly) return text(405, 'Only GET and HEAD.\n', { allow: 'GET, HEAD' })
  try {
    const row = await env.STATS_DB.prepare('SELECT COALESCE(SUM(count), 0) AS total FROM download_daily').first()
    return jsonResponse({ total: Number(row?.total) || 0 }, headOnly, SHORT)
  } catch {
    // An unmigrated local database or a passing fault of D1: the site shows no number.
    return jsonResponse({ total: 0 }, headOnly, 'no-store')
  }
}

async function handleStats(request, env) {
  const headOnly = request.method === 'HEAD'
  if (request.method !== 'GET' && !headOnly) return text(405, 'Only GET and HEAD.\n', { allow: 'GET, HEAD' })
  if (!await signedIn(request, env)) return text(403, 'Sign in to see this.\n')
  try {
    const { results } = await env.STATS_DB.prepare(
      'SELECT day, kind, version, platform, country, count FROM download_daily ORDER BY day'
    ).all()
    return jsonResponse({ rows: results, app: await appStats(env.STATS_DB) }, headOnly, 'private, no-store')
  } catch {
    return text(502, 'The counts cannot be read right now. Try again later.\n')
  }
}

let accessKeys = []

// Whether Cloudflare Access signed this request in: its token, for this application, still valid.
// Any fault is a no.
async function signedIn(request, env) {
  try {
    if (!env.ACCESS_TEAM || !env.ACCESS_AUD) return false
    const [head, body, signature, extra] = (request.headers.get('cf-access-jwt-assertion') ?? '').split('.')
    if (!signature || extra !== undefined) return false
    const { alg, kid } = JSON.parse(new TextDecoder().decode(base64url(head)))
    if (alg !== 'RS256' || !kid) return false
    let jwk = accessKeys.find(key => key.kid === kid)
    if (!jwk) {
      const response = await fetch(`${env.ACCESS_TEAM}/cdn-cgi/access/certs`)
      if (!response.ok) return false
      accessKeys = (await response.json()).keys
      jwk = accessKeys.find(key => key.kid === kid)
      if (!jwk) return false
    }
    const algorithm = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }
    const key = await crypto.subtle.importKey('jwk', { kty: jwk.kty, n: jwk.n, e: jwk.e }, algorithm, false, ['verify'])
    if (!await crypto.subtle.verify(algorithm.name, key, base64url(signature), new TextEncoder().encode(`${head}.${body}`))) return false
    const claims = JSON.parse(new TextDecoder().decode(base64url(body)))
    const now = Date.now() / 1000
    return claims.iss === env.ACCESS_TEAM && [claims.aud].flat().includes(env.ACCESS_AUD) &&
      claims.exp > now && !(claims.nbf > now + 60)
  } catch {
    return false
  }
}

function base64url(value) {
  return Uint8Array.from(atob(value.replace(/-/g, '+').replace(/_/g, '/')), char => char.charCodeAt(0))
}

function jsonResponse(payload, headOnly, cacheControl) {
  const body = JSON.stringify(payload)
  return new Response(headOnly ? null : body, {
    status: 200,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': cacheControl,
      'x-content-type-options': 'nosniff'
    }
  })
}

// The first byte and the number of bytes of an R2 range.
function span(range, size) {
  if ('suffix' in range && range.suffix !== undefined) {
    const count = Math.min(range.suffix, size)
    return [size - count, count]
  }
  const start = range.offset ?? 0
  return [start, range.length ?? size - start]
}

function contentType(key) {
  if (key.endsWith('.tar.gz')) return 'application/gzip'
  if (key.endsWith('.zip')) return 'application/zip'
  if (key.endsWith('.exe')) return 'application/vnd.microsoft.portable-executable'
  if (key.endsWith('.dmg')) return 'application/x-apple-diskimage'
  if (key.endsWith('.apk')) return 'application/vnd.android.package-archive'
  if (key.endsWith('.deb')) return 'application/vnd.debian.binary-package'
  if (key.endsWith('.rpm')) return 'application/x-rpm'
  if (key.endsWith('.json')) return 'application/json; charset=utf-8'
  if (key.endsWith('.sha256') || key.endsWith('.signed') || key.endsWith('.sig') || key.startsWith('latest/')) return 'text/plain; charset=utf-8'
  return 'application/octet-stream'
}

function notFound() {
  return text(404, 'There is no download here.\n')
}

function text(status, body, extra = {}) {
  return new Response(body, {
    status,
    headers: { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store', ...extra }
  })
}
