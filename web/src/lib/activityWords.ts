import type { Activity, Actor } from "../api/types";
import { RUN_ENDED, WORDS } from "../../../contract/activityWords";

const detail = (entry: Activity, name: string): string | undefined => {
  const { details } = entry;
  if (!details || typeof details !== "object" || Array.isArray(details)) return undefined;
  const value = (details as Record<string, unknown>)[name];
  return typeof value === "string" ? value : undefined;
};

export function activityWords(entry: Activity): string {
  if (entry.action === "run.finished") {
    const status = detail(entry, "status");
    return (status && RUN_ENDED[status]) || "ended a run";
  }
  const known = Object.hasOwn(WORDS, entry.action) ? WORDS[entry.action] : undefined;
  if (known) return known;
  const [thing, ...rest] = entry.action.split(".");
  const plain = rest.join(" ").replaceAll("_", " ");
  // Newer computers may record what this app has no words for.
  return thing === "tool" && plain ? `used ${plain}` : `${thing} ${plain}`.replaceAll("_", " ").trim();
}

/** Who an entry is about: a run is ended by zerohead, but it was its agent that worked. */
export function activityActor(entry: Activity): Actor {
  const agent = entry.action === "run.finished" ? detail(entry, "agent_id") : undefined;
  return agent ? `agent:${agent}` : entry.actor;
}
