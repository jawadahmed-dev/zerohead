/** Counts a press on this website (worker/telemetry.js): no ID, no cookie, and nothing when the browser asks not to be tracked. */
export function countPress(event: 'copy_install_unix' | 'copy_install_windows' | 'get_started' | 'github') {
  const nav = navigator as Navigator & { globalPrivacyControl?: boolean }
  if (nav.doNotTrack === '1' || nav.globalPrivacyControl) return
  void fetch('/api/count', { method: 'POST', body: JSON.stringify({ event }), keepalive: true }).catch(() => {})
}
