/**
 * zerohead's desktop app (`desktop/`) shows this app in a window of its own and says so before
 * the page starts. It shows the notifications itself, so the page offers no push there.
 */

export interface DesktopApp {
  version: string;
  platform: "windows" | "macos" | "linux";
}

declare global {
  interface Window {
    __ZEROHEAD_DESKTOP__?: DesktopApp;
  }
}

/** The desktop app this page is in, or null in a browser. */
export function desktopApp(): DesktopApp | null {
  return (typeof window === "undefined" ? undefined : window.__ZEROHEAD_DESKTOP__) ?? null;
}

/**
 * Calls `go` with the screen of a clicked notification. The desktop app loads the page again
 * when nobody answers, so an answered one keeps what is typed and not sent.
 */
export function onDesktopNavigate(go: (path: string) => void): () => void {
  const listener = (event: Event) => {
    const path = event instanceof CustomEvent ? (event.detail as unknown) : null;
    if (typeof path !== "string" || !/^\/(?!\/)/.test(path)) return;
    event.preventDefault();
    go(path);
  };
  window.addEventListener("zerohead:navigate", listener);
  return () => window.removeEventListener("zerohead:navigate", listener);
}
