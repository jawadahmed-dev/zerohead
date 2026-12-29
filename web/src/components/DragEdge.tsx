import { useRef, useState, type CSSProperties, type KeyboardEvent, type PointerEvent } from "react";

const STEP = 24;

/** One part of the page whose width the owner sets. Its CSS reads `variable` while `data-sized` is on the parent. */
export interface SizedPart {
  /** Where this device keeps the width. */
  key: string;
  variable: `--${string}`;
  label: string;
  min: number;
  max: number;
  /** What the rest of the parent keeps. The same number is in the CSS. */
  rest: number;
  /** The side of the edge the part is on. It is the edge's neighbour there. */
  side: "left" | "right";
}

/** How wide the part is on this device, or null for its own width. */
export function useKeptWidth({ key, min, max }: SizedPart): [number | null, (width: number | null) => void] {
  const [width, setWidth] = useState<number | null>(() => {
    try {
      const kept = Number(localStorage.getItem(key));
      return kept >= min && kept <= max ? kept : null;
    } catch {
      return null;
    }
  });
  return [
    width,
    (next) => {
      setWidth(next);
      try {
        if (next === null) localStorage.removeItem(key);
        else localStorage.setItem(key, String(next));
      } catch {
        // The width then lasts as long as the page.
      }
    },
  ];
}

/** What the parent of the part gets. */
export const sizedProps = (part: SizedPart, width: number | null) =>
  width === null ? {} : { "data-sized": "", style: { [part.variable]: `${width}px` } as CSSProperties };

/** The edge of a part. Drag it, or use the arrow keys. */
export function DragEdge({ part, width, onWidth }: { part: SizedPart; width: number | null; onWidth: (width: number | null) => void }) {
  const { min, max } = part;
  /** Which way the pointer goes to make the part wider. */
  const wider = part.side === "left" ? 1 : -1;
  const edge = useRef<HTMLDivElement>(null);
  /** Where he took it, how wide the part was then, and the width it has now. */
  const drag = useRef<{ from: number; was: number; width: number | null } | null>(null);

  const main = () => edge.current!.parentElement!;
  const most = () => Math.max(min, Math.min(max, main().clientWidth - part.rest));
  const fit = (to: number) => Math.round(Math.min(most(), Math.max(min, to)));
  const now = () => {
    const beside = part.side === "left" ? edge.current!.previousElementSibling : edge.current!.nextElementSibling;
    return (beside as HTMLElement | null)?.offsetWidth ?? min;
  };

  /** Straight to the page: drawing the whole page for each step would make it stick. */
  function show(to: number | null) {
    if (to === null) {
      main().style.removeProperty(part.variable);
      delete main().dataset.sized;
    } else {
      main().style.setProperty(part.variable, `${to}px`);
      main().dataset.sized = "";
    }
  }
  function start(event: PointerEvent<HTMLDivElement>) {
    if (event.button !== 0) return;
    event.preventDefault();
    edge.current!.focus({ preventScroll: true });
    edge.current!.setPointerCapture(event.pointerId);
    drag.current = { from: event.clientX, was: now(), width: null };
  }
  function move(event: PointerEvent<HTMLDivElement>) {
    if (!drag.current) return;
    drag.current.width = fit(drag.current.was + wider * (event.clientX - drag.current.from));
    show(drag.current.width);
  }
  function end(event: PointerEvent<HTMLDivElement>) {
    // He can let go further on than the last move that was told. A press alone changes nothing.
    if (event.clientX !== drag.current?.from) move(event);
    const to = drag.current?.width ?? null;
    drag.current = null;
    if (to !== null) onWidth(to);
  }
  /** Taken away from him, so it goes back to what it was. */
  function cancel() {
    if (!drag.current) return;
    drag.current = null;
    show(width);
  }
  function key(event: KeyboardEvent) {
    const to = { ArrowLeft: now() - wider * STEP, ArrowRight: now() + wider * STEP, Home: wider > 0 ? min : max, End: wider > 0 ? max : min }[event.key];
    if (to === undefined || event.altKey || event.ctrlKey || event.metaKey) return;
    event.preventDefault();
    onWidth(fit(to));
  }
  return (
    <div
      ref={edge}
      className="drag-edge"
      role="separator"
      aria-orientation="vertical"
      aria-label={part.label}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={width ?? min}
      aria-valuetext={`${width ?? min} pixels`}
      tabIndex={0}
      title="Drag to change the width. Double-click to reset it."
      onPointerDown={start}
      onPointerMove={move}
      onPointerUp={end}
      onPointerCancel={cancel}
      onDoubleClick={() => onWidth(null)}
      onKeyDown={key}
    />
  );
}
