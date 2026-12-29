import { newestApp, takeReload } from "./staleApp";

/**
 * The desktop app has no address bar to reload with, so its page takes a new zerohead by itself. It
 * uses no service worker: the computer that serves the page is this one, and a worker would show the
 * old app once more after every update.
 */

const LOOK_AGAIN_MS = 3_000;

/** Takes away the worker and the files an older version of the page left. */
export async function dropServiceWorker(): Promise<void> {
  try {
    const workers = await navigator.serviceWorker?.getRegistrations();
    await Promise.all((workers ?? []).map((worker) => worker.unregister()));
    if (typeof caches !== "undefined") await Promise.all((await caches.keys()).map((key) => caches.delete(key)));
  } catch {
    // Nothing to take away, or not allowed to.
  }
}

/** Whether loading the page again would lose something: words, files, a recording or an open question. */
export function holdsWork(): boolean {
  if (document.querySelector('[role="dialog"], [role="alertdialog"], [role="menu"], .chat-chip, .media-chip')) return true;
  if (document.querySelector('.voice-dictate:is([data-state="recording"], [data-state="transcribing"])')) return true;
  for (const field of document.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>("textarea, input")) {
    const typed = field.tagName === "TEXTAREA" || field === document.activeElement;
    if (typed && field.value !== "") return true;
  }
  // The guard of unsaved changes listens for this, and stops it while there are any.
  return !window.dispatchEvent(new Event("beforeunload", { cancelable: true }));
}

/**
 * Loads the page again when the computer serves a newer app than the one that runs, as soon as
 * nothing would be lost. Call it when the connection is there again. Returns how to stop.
 */
export function takeNewerApp(reload: () => void = () => window.location.reload()): () => void {
  let stopped = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const tryIt = async () => {
    if (stopped) return;
    if (holdsWork()) {
      timer = setTimeout(() => void tryIt(), LOOK_AGAIN_MS);
      return;
    }
    // Asked again: it may have been a while, and the computer has to answer now.
    const newest = await newestApp();
    if (stopped || newest) return;
    if (newest === false && !holdsWork() && takeReload()) {
      await dropServiceWorker();
      reload();
      return;
    }
    timer = setTimeout(() => void tryIt(), LOOK_AGAIN_MS);
  };
  void newestApp().then((newest) => {
    if (newest !== true) void tryIt();
  });
  return () => {
    stopped = true;
    clearTimeout(timer);
  };
}
