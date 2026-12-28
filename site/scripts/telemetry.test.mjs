// Usage statistics (worker/telemetry.js) against SQLite with the real migrations, in Node:
//   node --test scripts/telemetry.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import { DatabaseSync } from 'node:sqlite'
import worker from '../worker/download.js'
import { appStats } from '../worker/telemetry.js'

// The parts of D1 the Worker uses.
function database() {
  const sqlite = new DatabaseSync(':memory:')
  const folder = new URL('../migrations/', import.meta.url)
  for (const file of readdirSync(folder).sort()) sqlite.exec(readFileSync(new URL(file, folder), 'utf8'))
  const statement = (sql, values = []) => ({
    bind: (...next) => statement(sql, next),
    all: async () => ({ results: sqlite.prepare(sql).all(...values).map(row => ({ ...row })) }),
    run: async () => { sqlite.prepare(sql).run(...values) }
  })
  return { sqlite, prepare: sql => statement(sql), batch: list => Promise.all(list.map(item => item.all())) }
}

const message = {
  install_id: '0f8fad5b-d9cb-469f-a165-70867728950e', version: '0.35.0', platform: 'linux-x86_64', opened: true,
  companies: 1, agents: 3, asked: 4, runs: 6, runs_failed: 1, tools: ['claude_code'], features: ['teams', 'routines']
}
function post(db, path, body, headers = {}) {
  const request = new Request(`https://zerohead.app${path}`, {
    method: 'POST', headers: { 'cf-connecting-ip': '203.0.113.9', ...headers }, body: typeof body === 'string' ? body : JSON.stringify(body)
  })
  Object.defineProperty(request, 'cf', { value: { country: 'DE' } })
  return worker.fetch(request, { STATS_DB: db })
}
const day = ago => new Date(Date.now() - ago * 86400_000).toISOString().slice(0, 10)

test('a message is one row a day, with a country and no address', async () => {
  const db = database()
  assert.equal((await post(db, '/api/telemetry', message)).status, 204)
  assert.equal((await post(db, '/api/telemetry', { ...message, runs: 7 })).status, 204)
  const rows = db.sqlite.prepare('SELECT * FROM app_daily').all()
  assert.equal(rows.length, 1)
  assert.equal(rows[0].runs, 7)
  assert.equal(rows[0].country, 'DE')
  assert.doesNotMatch(JSON.stringify(rows), /203\.0\.113/)
})

test('anything but the known fields and values is refused', async () => {
  const db = database()
  const { runs, ...missing } = message
  for (const bad of [missing, { ...message, name: 'Ada' }, { ...message, install_id: 'me@example.com' }, { ...message, runs: -1 },
    { ...message, version: 'x' }, { ...message, tools: ['secret'] }, { ...message, features: ['teams', 'teams'] },
    [], 'null', '{', 'x'.repeat(5000)]) {
    assert.equal((await post(db, '/api/telemetry', bad)).status, 400, JSON.stringify(bad).slice(0, 80))
  }
  assert.equal(db.sqlite.prepare('SELECT COUNT(*) AS n FROM app_daily').get().n, 0)
  assert.equal((await worker.fetch(new Request('https://zerohead.app/api/telemetry'), { STATS_DB: db })).status, 405)
  assert.equal((await post(undefined, '/api/telemetry', message)).status, 503)
})

test('old rows go', async () => {
  const db = database()
  db.sqlite.prepare(`INSERT INTO app_daily VALUES (?, 'old', '0.1.0', 'linux-x86_64', 'DE', 1, 1, 1, 1, 1, 0, '[]', '[]')`).run(day(401))
  await post(db, '/api/telemetry', message)
  assert.equal(db.sqlite.prepare('SELECT COUNT(*) AS n FROM app_daily').get().n, 1)
})

test('presses are counted from this site only', async () => {
  const db = database()
  const same = { 'sec-fetch-site': 'same-origin' }
  assert.equal((await post(db, '/api/count', { event: 'get_started' })).status, 403)
  assert.equal((await post(db, '/api/count', { event: 'other' }, same)).status, 400)
  for (let i = 0; i < 2; i++) assert.equal((await post(db, '/api/count', { event: 'get_started' }, same)).status, 204)
  assert.deepEqual((await appStats(db)).site, [{ name: 'get_started', count: 2 }])
})

test('the sums: who used it, who came back, and no install ID', async () => {
  const db = database()
  const add = (id, ago, { opened = 1, runs = 1, failed = 0, version = '0.35.0', tools = '["codex"]' } = {}) => db.sqlite.prepare(
    `INSERT INTO app_daily VALUES (?, ?, ?, 'linux-x86_64', 'DE', ?, 1, 1, 0, ?, ?, ?, '["teams"]')`).run(day(ago), id, version, opened, runs, failed, tools)
  add('stayed', 20, { version: '0.34.0' })
  add('stayed', 2)
  add('left', 20)
  add('idle', 1, { opened: 0, runs: 0, tools: '[]' })
  const stats = await appStats(db)
  assert.deepEqual(stats.totals, {
    installs: 3, used_month: 2, used_week: 1, had_run: 2, asked: 0, runs: 3, runs_failed: 0, new_installs: 2, came_back: 1
  })
  assert.deepEqual(stats.days.map(row => [row.installs, row.used]), [[2, 2], [1, 1], [1, 0]])
  assert.deepEqual(stats.versions, [{ name: '0.35.0', installs: 3 }])
  assert.deepEqual(stats.tools, [{ name: 'codex', installs: 2 }])
  assert.doesNotMatch(JSON.stringify(stats), /stayed|idle/)
})
