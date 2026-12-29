// Google Analytics, only after the visitor allowed it (components/CookieChoice.tsx). Before that
// nothing is loaded from Google and no cookie is set.
const KEY = 'zerohead.analytics'
const THIRTEEN_MONTHS = 60 * 60 * 24 * 395

type Answer = 'yes' | 'no'
type AnalyticsWindow = Window & { dataLayer?: unknown[] } & Record<`ga-disable-${string}`, boolean | undefined>
const page = () => window as unknown as AnalyticsWindow
let running = false

export function asksNotToBeTracked() {
  const nav = navigator as Navigator & { globalPrivacyControl?: boolean }
  return nav.doNotTrack === '1' || Boolean(nav.globalPrivacyControl)
}

export function savedAnswer(): Answer | null {
  try {
    const answer = localStorage.getItem(KEY)
    return answer === 'yes' || answer === 'no' ? answer : null
  } catch {
    return null
  }
}

export function saveAnswer(answer: Answer) {
  try {
    localStorage.setItem(KEY, answer)
  } catch {
    // The answer still applies to this page when storage is blocked.
  }
}

// gtag.js reads the arguments object itself: an array is ignored.
function gtag(..._: unknown[]) {
  (page().dataLayer ??= []).push(arguments)
}

export function startAnalytics(id: string) {
  page()[`ga-disable-${id}`] = false
  if (running) return
  running = true
  gtag('consent', 'default', {
    ad_storage: 'denied', ad_user_data: 'denied', ad_personalization: 'denied', analytics_storage: 'granted',
  })
  gtag('js', new Date())
  gtag('config', id, {
    allow_google_signals: false,
    allow_ad_personalization_signals: false,
    cookie_expires: THIRTEEN_MONTHS,
    cookie_update: false,
    cookie_flags: 'SameSite=Lax;Secure',
  })
  const script = document.createElement('script')
  script.async = true
  script.src = `https://www.googletagmanager.com/gtag/js?id=${id}`
  document.head.append(script)
}

export function stopAnalytics(id: string) {
  page()[`ga-disable-${id}`] = true
  for (const cookie of document.cookie.split('; ')) {
    const name = cookie.split('=')[0]
    if (name !== '_ga' && !name.startsWith('_ga_')) continue
    // Google sets them for the whole domain, whatever cookie_domain says, and only the same domain deletes them.
    for (const domain of ['', `; Domain=${location.hostname}`]) document.cookie = `${name}=; Max-Age=0; Path=/; SameSite=Lax; Secure${domain}`
  }
}

/** Says nothing to anybody until analytics runs. */
export function sendEvent(name: string, details: Record<string, string> = {}) {
  if (running) gtag('event', name, details)
}

/** Another tab changed the answer. */
export function onAnswerElsewhere(heard: (answer: Answer | null) => void) {
  const changed = (event: StorageEvent) => { if (event.key === KEY || event.key === null) heard(savedAnswer()) }
  addEventListener('storage', changed)
  return () => removeEventListener('storage', changed)
}
