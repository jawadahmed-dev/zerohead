import { play, type Mood } from "@zerohead/design/character";
import { useEffect, useRef } from "react";
import type { BotLook } from "../../api/types";
import "./character.css";

/**
 * A bot's character. What it does is always said in words beside it, so it is hidden from screen
 * readers. With reduced motion it stands still in the pose of what it does.
 */
export function Character({ look, mood = "idle", small = false }: { look: BotLook; mood?: Mood; small?: boolean }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const playing = useRef<ReturnType<typeof play>>(undefined);
  useEffect(() => {
    playing.current = play(canvas.current!, { look, mood, small });
    return playing.current.stop;
    // The next effect keeps it in step.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  useEffect(() => {
    playing.current?.change({ look, mood, small });
  }, [look, mood, small]);
  return <canvas ref={canvas} className="character" data-mood={mood} aria-hidden="true" />;
}
