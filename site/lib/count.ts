import { asksNotToBeTracked, sendEvent } from './analytics'

/** Counts a press on this website (worker/telemetry.js): no ID, no cookie, and nothing when the browser asks not to be tracked. Analytics hears of it too, where the visitor allowed that. */
export function countPress(event: 'copy_install_unix' | 'copy_install_windows' | 'get_started' | 'github') {
  if (asksNotToBeTracked()) return
  sendEvent(event)
  void fetch('/api/count', { method: 'POST', body: JSON.stringify({ event }), keepalive: true }).catch(() => {})
}
