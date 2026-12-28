import { useMemo, useRef, useState, type DragEvent, type KeyboardEvent } from "react";
import { useArrangeAgents, useUpdateAgent } from "../../api/hooks";
import { useApi } from "../../api/provider";
import { hasAgentOrder } from "../../api/serverInfo";
import type { Agent, AgentId, Team, TeamId } from "../../api/types";
import { formatErrorMessage } from "../../lib/errors";
import { agentAboveTeam, agentsByTeam, placeBeside, teamsToJoin } from "../../lib/teams";
import { ConfirmSheet } from "../ConfirmSheet";

const DRAG_TYPE = "application/x-zerohead-agent";

type Side = "before" | "after";
type Mark = { id: string; side: Side | "inside" };

/**
 * The owner puts the agents in another order: by dragging a row, with Alt and an arrow key, or with
 * the arrows of `step`. Dropping one on another team asks first, because it then reports to
 * somebody else. In the `tree` only agents under the same one can change places, since the tree
 * itself says who is under whom.
 */
export function useArrange(companyId: string | null, agents: readonly Agent[], teams: readonly Team[], tree = false) {
  const { connection } = useApi();
  const on = hasAgentOrder(connection.server) && companyId !== null;
  const arrange = useArrangeAgents();
  const update = useUpdateAgent();
  const [dragged, setDragged] = useState<AgentId | null>(null);
  const [mark, setMark] = useState<Mark | null>(null);
  const [asking, setAsking] = useState<{ agent: Agent; team: Team | null; order: AgentId[] } | null>(null);
  const [said, setSaid] = useState("");
  const [error, setError] = useState<string | null>(null);
  const focus = useRef<HTMLElement | null>(null);

  const sections = useMemo(() => agentsByTeam(agents, teams), [agents, teams]);
  const order = useMemo(() => sections.flatMap((section) => section.agents.map((a) => a.id)), [sections]);
  const byId = useMemo(() => new Map(agents.map((a) => [a.id, a])), [agents]);
  const teamOf = (agent: Agent) => teams.find((t) => t.id === agent.team_id) ?? null;

  /** The agents it can change places with, in the order they are drawn, itself among them. */
  function peers(agent: Agent): Agent[] {
    const team = teamOf(agent);
    const section = sections.find((one) => (one.team?.id ?? null) === (team?.id ?? null))?.agents ?? [];
    if (!tree) return section;
    return section.filter(
      (a) => Boolean(a.independent) === Boolean(agent.independent) && (team || bossOf(a) === bossOf(agent)),
    );
  }
  const bossOf = (agent: Agent) => (agent.reports_to && byId.has(agent.reports_to) ? agent.reports_to : null);

  function canJoin(agent: Agent, team: Team | null): boolean {
    if (agent.independent || agent.team_id === (team?.id ?? null)) return false;
    return team ? teamsToJoin(agent, agents, teams).some((one) => one.team.id === team.id) : teamOf(agent) !== null;
  }

  async function save(next: AgentId[], agent: Agent, words?: string) {
    if (!companyId) return;
    setError(null);
    try {
      await arrange.mutateAsync({ company_id: companyId, agent_ids: next });
      const mates = peers(agent).map((a) => a.id);
      const now = next.filter((id) => mates.includes(id));
      setSaid(words ?? `${agent.name} is now ${now.indexOf(agent.id) + 1} of ${now.length}.`);
    } catch (err) {
      setError(formatErrorMessage(err, "The new order was not saved."));
    }
  }

  function drop(agent: Agent, target: Agent, side: Side) {
    const next = placeBeside(order, agent.id, target.id, side);
    const team = teamOf(target);
    if (canJoin(agent, team)) setAsking({ agent, team, order: next });
    else if (next.some((id, i) => id !== order[i])) void save(next, agent);
  }

  /** One place up or down among its peers. False when it is already first or last. */
  function step(agent: Agent, by: -1 | 1): boolean {
    const mates = peers(agent);
    const target = mates[mates.findIndex((a) => a.id === agent.id) + by];
    if (!on || !target || arrange.isPending) return false;
    void save(placeBeside(order, agent.id, target.id, by < 0 ? "before" : "after"), agent);
    return true;
  }

  const moving = dragged ? (byId.get(dragged) ?? null) : null;
  const holds = (event: DragEvent) => Array.from(event.dataTransfer.types).includes(DRAG_TYPE);
  const end = () => {
    setDragged(null);
    setMark(null);
  };
  const leave = (event: DragEvent<HTMLElement>) => {
    if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setMark(null);
  };

  function rowProps(agent: Agent) {
    if (!on) return {};
    const sideOf = (event: DragEvent<HTMLElement>): Side => {
      const box = event.currentTarget.getBoundingClientRect();
      return event.clientY < box.top + box.height / 2 ? "before" : "after";
    };
    const takes = (event: DragEvent) =>
      moving !== null &&
      moving.id !== agent.id &&
      holds(event) &&
      (peers(moving).some((a) => a.id === agent.id) || canJoin(moving, teamOf(agent)));
    return {
      draggable: !arrange.isPending,
      "data-dragged": dragged === agent.id || undefined,
      "data-drop": mark?.id === agent.id ? mark.side : undefined,
      onDragStart: (event: DragEvent<HTMLElement>) => {
        event.stopPropagation();
        event.dataTransfer.effectAllowed = "move";
        event.dataTransfer.setData(DRAG_TYPE, agent.id);
        setDragged(agent.id);
      },
      onDragEnd: end,
      onDragOver: (event: DragEvent<HTMLElement>) => {
        event.stopPropagation();
        if (!takes(event)) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = "move";
        const side = sideOf(event);
        setMark((prev) => (prev?.id === agent.id && prev.side === side ? prev : { id: agent.id, side }));
      },
      onDragLeave: leave,
      onDrop: (event: DragEvent<HTMLElement>) => {
        event.stopPropagation();
        if (!moving || !takes(event)) return;
        event.preventDefault();
        drop(moving, agent, sideOf(event));
        end();
      },
      onKeyDown: (event: KeyboardEvent<HTMLElement>) => {
        if (!event.altKey || (event.key !== "ArrowUp" && event.key !== "ArrowDown")) return;
        event.preventDefault();
        focus.current = event.target as HTMLElement;
        // The browser drops the focus of a row that moves in the page.
        if (step(agent, event.key === "ArrowUp" ? -1 : 1)) requestAnimationFrame(() => focus.current?.focus());
      },
    };
  }

  /** A team takes an agent dropped anywhere in its outline, as its last one. */
  function teamProps(team: Team) {
    if (!on) return {};
    const takes = (event: DragEvent) => moving !== null && holds(event) && canJoin(moving, team);
    return {
      "data-drop": mark?.id === `team:${team.id}` ? "inside" : undefined,
      onDragOver: (event: DragEvent<HTMLElement>) => {
        event.stopPropagation();
        if (!takes(event)) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = "move";
        setMark((prev) => (prev?.id === `team:${team.id}` ? prev : { id: `team:${team.id}`, side: "inside" }));
      },
      onDragLeave: leave,
      onDrop: (event: DragEvent<HTMLElement>) => {
        event.stopPropagation();
        if (!moving || !takes(event)) return;
        event.preventDefault();
        const last = sections.find((one) => one.team?.id === team.id)?.agents.at(-1);
        setAsking({ agent: moving, team, order: last ? placeBeside(order, moving.id, last.id, "after") : order });
        end();
      },
    };
  }

  const bossName = (id: AgentId | null) => (id ? (byId.get(id)?.name ?? "you") : "you");
  const ask = asking && {
    title: asking.team ? `Move ${asking.agent.name} to ${asking.team.name}?` : `Take ${asking.agent.name} out of the team?`,
    body: asking.team
      ? `${asking.agent.name} will report to ${bossName(agentAboveTeam(asking.team.id, teams))}.`
      : `${asking.agent.name} still reports to ${bossName(bossOf(asking.agent))}.`,
    action: asking.team ? "Move" : "Take out",
  };

  return {
    on,
    rowProps,
    teamProps,
    step,
    busy: arrange.isPending,
    canStep: (agent: Agent, by: -1 | 1) => {
      const mates = peers(agent);
      return Boolean(mates[mates.findIndex((a) => a.id === agent.id) + by]);
    },
    feedback: on ? (
      <>
        <span role="status" className="sr-only">{said}</span>
        {error ? <p role="alert" className="arrange-error">{error}</p> : null}
        {asking && ask ? (
          <ConfirmSheet
            open
            {...ask}
            onClose={() => setAsking(null)}
            onConfirm={async () => {
              const team: TeamId | null = asking.team?.id ?? null;
              await update.mutateAsync({ company_id: companyId!, agent_id: asking.agent.id, team_id: team });
              setAsking(null);
              await save(asking.order, asking.agent, `${asking.agent.name} is ${asking.team ? `in ${asking.team.name}` : "in no team"} now.`);
            }}
          />
        ) : null}
      </>
    ) : null,
  };
}
