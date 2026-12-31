// Usage statistics (plan/54), kept in the D1 database zerohead-site-stats:
//   - POST /api/telemetry: one message a day from each zerohead that has them on. The fields are
//     TelemetryMessage in crates/core/src/telemetry.rs; anything else in it is refused.
//   - POST /api/count: a press on this website, such as copying the install command. No ID.
//     A press on a download button names the file and is counted with the downloads (download.js).
// Neither the sender's IP address nor its user agent is read into the database, only the country
// Cloudflare names. The owner reads the sums at /stats (appStats).

const KEEP_DAYS = 400
const MAX_BYTES = 2048
const MAX_COUNT = 1_000_000
const PLATFORMS = ['linux-x86_64', 'macos-aarch64', 'windows-x86_64']
const TOOLS = ['claude_code', 'codex', 'opencode', 'cursor', 'pi', 'antigravity', 'http', 'process',
  'acp_gemini', 'acp_grok', 'acp_copilot', 'acp_goose', 'acp_qwen', 'acp_kimi', 'acp_vibe', 'acp_other']
const FEATURES = ['browser', 'budgets', 'chat_bridge', 'connect', 'connectors', 'projects', 'routines', 'teams', 'trackers', 'triggers']
const SITE_EVENTS = ['copy_install_unix', 'copy_install_windows', 'get_started', 'github']

const isCount = value => Number.isInteger(value) && value >= 0
const isListOf = known => value => Array.isArray(value) && value.length <= known.length &&
  new Set(value).size === value.length && value.every(item => known.includes(item))
const FIELDS = {
  install_id: value => typeof value === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(value),
  version: value => typeof value === 'string' && value.length <= 32 && /^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$/.test(value),
  platform: value => PLATFORMS.includes(value),
  opened: value => typeof value === 'boolean',
  companies: isCount,
  agents: isCount,
  asked: isCount,
  runs: isCount,
  runs_failed: isCount,
  tools: isListOf(TOOLS),
  features: isListOf(FEATURES)
}

export function readMessage(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const names = Object.keys(FIELDS)
  if (Object.keys(value).length !== names.length) return null
  return names.every(name => Object.hasOwn(value, name) && FIELDS[name](value[name])) ? value : null
}

const answer = (status, extra = {}) => new Response(null, { status, headers: { 'cache-control': 'no-store', ...extra } })
const today = () => new Date().toISOString().slice(0, 10)

async function flooded(request, env) {
  if (!env.WRITES) return false
  return !(await env.WRITES.limit({ key: request.headers.get('cf-connecting-ip') ?? '' })).success
}

async function readJson(request) {
  if (Number(request.headers.get('content-length')) > MAX_BYTES) return null
  const text = await request.text()
  if (text.length > MAX_BYTES) return null
  try { return JSON.parse(text) } catch { return null }
}

export async function handleTelemetry(request, env, country) {
  if (request.method !== 'POST') return answer(405, { allow: 'POST' })
  if (await flooded(request, env)) return answer(429)
  const message = readMessage(await readJson(request))
  if (!message) return answer(400)
  if (!env.STATS_DB) return answer(503)
  const count = name => Math.min(message[name], MAX_COUNT)
  try {
    // A message whose answer was lost comes again, with the same counts and more: the last one stays.
    await env.STATS_DB.batch([
      env.STATS_DB.prepare(
        `INSERT OR REPLACE INTO app_daily
           (day, install_id, version, platform, country, opened, companies, agents, asked, runs, runs_failed, tools, features)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)`
      ).bind(today(), message.install_id, message.version, message.platform, country, message.opened ? 1 : 0,
        count('companies'), count('agents'), count('asked'), count('runs'), count('runs_failed'),
        JSON.stringify(message.tools), JSON.stringify(message.features)),
      env.STATS_DB.prepare(`DELETE FROM app_daily WHERE day < date('now', '-${KEEP_DAYS} days')`)
    ])
    return answer(204)
  } catch {
    return answer(503)
  }
}

export async function handleCount(request, env, country, countDownload) {
  if (request.method !== 'POST') return answer(405, { allow: 'POST' })
  if (await flooded(request, env)) return answer(429)
  if (request.headers.get('sec-fetch-site') !== 'same-origin') return answer(403)
  const { event, file } = await readJson(request) ?? {}
  if (event === 'download') {
    try {
      return answer(await countDownload(file) ? 204 : 400)
    } catch {
      return answer(204) // The bucket's fault is not the visitor's problem.
    }
  }
  if (!SITE_EVENTS.includes(event)) return answer(400)
  try {
    await env.STATS_DB.prepare(
      `INSERT INTO site_daily (day, event, country, count) VALUES (?1, ?2, ?3, 1)
       ON CONFLICT (day, event, country) DO UPDATE SET count = count + 1`
    ).bind(today(), event, country).run()
  } catch {
    // A missing or failing database is not the visitor's problem.
  }
  return answer(204)
}

// Someone used that install that day: an app connected, or its owner wrote something.
const USED = '(opened = 1 OR asked > 0)'
const LAST_30 = "day > date('now', '-30 days')"

// The sums the owner sees. No install ID leaves the database.
export async function appStats(db) {
  const each = column => `SELECT value AS name, COUNT(DISTINCT install_id) AS installs
    FROM app_daily, json_each(app_daily.${column}) WHERE ${LAST_30} GROUP BY value ORDER BY installs DESC, name`
  const latest = column => `SELECT ${column} AS name, COUNT(*) AS installs FROM
    (SELECT ${column}, MAX(day) FROM app_daily WHERE ${LAST_30} GROUP BY install_id)
    GROUP BY ${column} ORDER BY installs DESC, name`
  const [totals, days, versions, platforms, countries, tools, features, site] = (await db.batch([
    `SELECT COUNT(DISTINCT install_id) AS installs,
       COUNT(DISTINCT CASE WHEN ${USED} THEN install_id END) AS used_month,
       COUNT(DISTINCT CASE WHEN ${USED} AND day > date('now', '-7 days') THEN install_id END) AS used_week,
       COUNT(DISTINCT CASE WHEN runs > runs_failed THEN install_id END) AS had_run,
       COALESCE(SUM(asked), 0) AS asked, COALESCE(SUM(runs), 0) AS runs, COALESCE(SUM(runs_failed), 0) AS runs_failed,
       (SELECT COUNT(*) FROM (SELECT MIN(day) AS first FROM app_daily GROUP BY install_id)
         WHERE first > date('now', '-37 days') AND first <= date('now', '-7 days')) AS new_installs,
       (SELECT COUNT(*) FROM (SELECT install_id, MIN(day) AS first FROM app_daily GROUP BY install_id) AS i
         WHERE first > date('now', '-37 days') AND first <= date('now', '-7 days')
           AND EXISTS (SELECT 1 FROM app_daily AS d WHERE d.install_id = i.install_id AND ${USED}
             AND d.day >= date(i.first, '+7 days'))) AS came_back
     FROM app_daily WHERE ${LAST_30}`,
    `SELECT day, COUNT(*) AS installs, SUM(CASE WHEN ${USED} THEN 1 ELSE 0 END) AS used
     FROM app_daily WHERE ${LAST_30} GROUP BY day ORDER BY day`,
    latest('version'), latest('platform'), latest('country'), each('tools'), each('features'),
    `SELECT event AS name, SUM(count) AS count FROM site_daily WHERE ${LAST_30} GROUP BY event ORDER BY count DESC, name`
  ].map(sql => db.prepare(sql)))).map(({ results }) => results)
  return { totals: totals[0], days, versions, platforms, countries, tools, features, site }
}
