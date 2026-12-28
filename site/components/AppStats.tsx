interface Installs { name: string; installs: number }
export interface AppStatsData {
  totals: {
    installs: number; used_month: number; used_week: number; had_run: number
    asked: number; runs: number; runs_failed: number; new_installs: number; came_back: number
  }
  days: { day: string; installs: number; used: number }[]
  versions: Installs[]
  platforms: Installs[]
  countries: Installs[]
  tools: Installs[]
  features: Installs[]
  site: { name: string; count: number }[]
}

const formatCount = (value: number) => new Intl.NumberFormat('en-US').format(value)
const words: Record<string, string> = {
  claude_code: 'Claude Code', codex: 'Codex', opencode: 'OpenCode', cursor: 'Cursor', pi: 'Pi', antigravity: 'Antigravity',
  http: 'A web service', process: 'A program', browser: 'Managed browser', budgets: 'Budgets', chat_bridge: 'Chat bridge',
  connect: 'zerohead Connect', connectors: 'Connected apps', projects: 'Projects', routines: 'Routines', teams: 'Teams',
  trackers: 'Project trackers', triggers: 'Triggers', copy_install_unix: 'Copied the Linux and macOS command',
  copy_install_windows: 'Copied the Windows command', get_started: 'Pressed Get started', github: 'Opened GitHub',
}

function Bars({ title, rows, total, note }: {
  title: string; rows: { name: string; value: number }[]; total?: number; note?: string
}) {
  if (!rows.length) return null
  const max = Math.max(1, total ?? 0, ...rows.map(row => row.value))
  return <section className="stats-section">
    <h3>{title}</h3>
    {note && <p className="stats-note">{note}</p>}
    <ul className="stats-list">
      {rows.map(row => <li key={row.name} className="stats-row">
        <div className="stats-row-head">
          <span className="stats-row-name">{row.name}</span>
          <span className="stats-row-meta">
            <strong>{formatCount(row.value)}</strong>
            {total ? <span className="stats-row-sub"> ({Math.round(row.value / total * 100)}%)</span> : null}
          </span>
        </div>
        <svg className="stats-bar" viewBox="0 0 100 6" preserveAspectRatio="none" aria-hidden="true">
          <rect className="stats-bar-track" x="0" y="0" width="100" height="6" />
          <rect className="stats-bar-fill" x="0" y="0" width={Math.round(row.value / max * 100)} height="6" />
        </svg>
      </li>)}
    </ul>
  </section>
}

export function AppStats({ app, countryLabel, platformLabel }: {
  app: AppStatsData; countryLabel: (code: string) => string; platformLabel: (platform: string) => string
}) {
  const { totals } = app
  const installs = (rows: Installs[], label = (name: string) => words[name] ?? name) =>
    rows.map(row => ({ name: label(row.name), value: row.installs }))
  const cards: [string, string][] = [
    ['Used in 7 days', formatCount(totals.used_week)],
    ['Used in 30 days', formatCount(totals.used_month)],
    ['Had a run succeed', formatCount(totals.had_run)],
    ['Came back after a week', totals.new_installs ? `${Math.round(totals.came_back / totals.new_installs * 100)}%` : '–'],
  ]
  return <section className="app-stats" aria-label="Use of the app">
    <h2 className="stats-part">How zerohead is used</h2>
    {totals.installs === 0 ? <div className="stats-empty" role="status">No usage statistics have arrived in the last 30 days.</div> : <>
      <p className="stats-note">
        From {formatCount(totals.installs)} {totals.installs === 1 ? 'install' : 'installs'} that sent usage statistics in the last 30 days.
        {' '}Their owners wrote {formatCount(totals.asked)} tasks and messages, and {formatCount(totals.runs)} runs ended, {formatCount(totals.runs_failed)} of them failed.
      </p>
      <div className="stats-summary">
        {cards.map(([label, value]) => <div key={label} className="stats-card">
          <span className="stats-card-label">{label}</span>
          <strong className="stats-card-value">{value}</strong>
        </div>)}
      </div>
      <Bars title="Used a day" rows={app.days.slice(-14).map(day => ({ name: day.day, value: day.used }))} />
      <Bars title="Agent tools" rows={installs(app.tools)} total={totals.installs} />
      <Bars title="What is set up" rows={installs(app.features)} total={totals.installs} />
      <Bars title="Running version" rows={installs(app.versions, name => `v${name}`)} total={totals.installs} />
      <Bars title="Installs by country" rows={installs(app.countries, countryLabel)} total={totals.installs} />
      <Bars title="Installs by platform" rows={installs(app.platforms, platformLabel)} total={totals.installs} />
    </>}
    <Bars title="On the website" note="Presses in the last 30 days. They are presses, not people."
      rows={app.site.map(row => ({ name: words[row.name] ?? row.name, value: row.count }))} />
    <p className="stats-note">
      “Used” means an app connected or the owner wrote something that day. People who turned statistics off, or run a build from source, are not in here. “Came back” is about installs first seen 7 to 37 days ago.
    </p>
  </section>
}
