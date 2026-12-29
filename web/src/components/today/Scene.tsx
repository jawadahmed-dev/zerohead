import type { ReactNode } from "react";
import { Link } from "react-router";
import type { Agent } from "../../api/types";
import type { AgentRowData } from "../../lib/useAgentRows";
import { AgentFace } from "../AgentFace";
import "./today.css";

/** Who stands in the landscape. More than these are one press away. */
const SHOWN = 6;

/** Those who wait for the owner stand first, then those at work, and each keeps its place after that. */
export function onStage(rows: readonly AgentRowData[]): AgentRowData[] {
  const rank = ({ line }: AgentRowData) => (line.needsYou ? 0 : line.ring === "working" ? 1 : 2);
  return [...rows].sort((a, b) => rank(a) - rank(b));
}

/**
 * The top of Today (plan/56): the team in the landscape, each doing what it does now. The sun is up
 * while something needs the owner, and the headline always says the same in words.
 */
export function Scene({
  sun,
  rows,
  hrefOf,
  children,
}: {
  sun: boolean;
  rows: readonly AgentRowData[];
  hrefOf: (agent: Agent) => string;
  children: ReactNode;
}) {
  const cast = onStage(rows);
  const more = cast.length - SHOWN;
  return (
    <header className="scene land-sky" data-sun={sun || undefined}>
      <div className="scene-ridge" aria-hidden="true">
        <span className="scene-sun land-sun" />
        <span className="scene-art land-art" />
        <span className="scene-art scene-art-left land-art" />
      </div>
      <div className="scene-words">{children}</div>
      {cast.length > 0 ? (
        <ul className="scene-cast" aria-label="Your team now">
          {cast.slice(0, SHOWN).map(({ agent, line }) => (
            <li key={agent.id}>
              <Link to={hrefOf(agent)}>
                <AgentFace id={agent.id} name={agent.name} ring={line.ring} stage />
                <span className="scene-name">{agent.name}</span>
                <span className="scene-doing" title={line.text}>{line.short ?? line.text}</span>
              </Link>
            </li>
          ))}
          {more > 0 ? (
            <li className="scene-more">
              <Link to="/agents">{more} more</Link>
            </li>
          ) : null}
        </ul>
      ) : null}
    </header>
  );
}
