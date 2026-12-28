import { useEffect, useLayoutEffect, useRef, type RefObject } from "react";
import { useLocation, useNavigationType } from "react-router";

/** How long a page may still grow into the place it is brought back to. */
const GROW_MS = 2_000;

/** What scrolls in the working area: the area itself, or the inner part of Settings. */
const scrollerIn = (pane: HTMLElement) => pane.querySelector<HTMLElement>(".settings-content") ?? pane;

/**
 * Starts every screen at its top, except when the owner comes back to it with Back. Then it is where
 * he left it, also when its rows arrive a moment later. His own scroll or press ends that at once.
 */
export function useKeptScroll(paneRef: RefObject<HTMLElement | null>): void {
  const { key, pathname, search } = useLocation();
  const type = useNavigationType();
  const places = useRef(new Map<string, number>());
  const here = useRef("");
  const path = pathname + search;

  useEffect(() => {
    const pane = paneRef.current;
    if (!pane) return;
    const note = (event: Event) => {
      if (event.target !== scrollerIn(pane)) return;
      places.current.set(here.current, (event.target as HTMLElement).scrollTop);
    };
    pane.addEventListener("scroll", note, { capture: true, passive: true });
    return () => pane.removeEventListener("scroll", note, { capture: true });
  }, [paneRef]);

  const before = useRef<string | null>(null);
  useLayoutEffect(() => {
    const pane = paneRef.current;
    const samePage = before.current === pathname;
    before.current = pathname;
    here.current = key;
    if (!pane) return;
    const top = type === "POP" ? places.current.get(key) : undefined;
    if (!top) {
      // Only another screen starts at its top: a filter in the address leaves the page where it is.
      if (!samePage) pane.scrollTop = 0;
      return;
    }

    let done = false;
    const put = () => {
      if (done) return;
      const scroller = scrollerIn(pane);
      scroller.scrollTop = top;
      if (Math.abs(scroller.scrollTop - top) < 1) stop();
    };
    const sizes = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(put);
    const watch = () => {
      sizes?.disconnect();
      for (const child of [pane, ...pane.children, ...scrollerIn(pane).children]) sizes?.observe(child);
      put();
    };
    const parts = new MutationObserver(watch);
    const timer = setTimeout(stop, GROW_MS);
    const own = ["wheel", "touchstart", "keydown", "pointerdown"] as const;
    function stop() {
      done = true;
      clearTimeout(timer);
      sizes?.disconnect();
      parts.disconnect();
      for (const name of own) pane!.removeEventListener(name, stop, { capture: true });
    }
    for (const name of own) pane.addEventListener(name, stop, { capture: true, passive: true });
    parts.observe(pane, { childList: true, subtree: true });
    watch();
    return stop;
  }, [key, path, pathname, paneRef, type]);
}
