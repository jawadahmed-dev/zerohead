import { Link } from "react-router";
import { useUsageWindows } from "../api/hooks";
import type { AdapterKind, Agent } from "../api/types";
import { subscriptionsLeft } from "../lib/governance";

/**
 * What is left of each subscription the team runs on (plan/56). Only a tool that reports it has a line,
 * and only until the time it named: after that nobody knows.
 */
export function SubscriptionLeft({ agents, now }: { agents: readonly Agent[]; now: number }) {
  const windows = useUsageWindows().data ?? [];
  const used = new Set<AdapterKind>(agents.map((agent) => agent.adapter));
  return subscriptionsLeft(windows.filter((one) => used.has(one.adapter)), now).map(({ adapter, name, left, until }) => (
    <Link key={adapter} to="/usage" className="monthly-spend">
      <span className="monthly-spend-line">
        {name}, until {until}
        <strong>{left > 0 ? `${left}% left` : "Used up"}</strong>
      </span>
      <progress aria-label={`${name} left`} max={100} value={left} />
    </Link>
  ));
}
