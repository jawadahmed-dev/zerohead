import { useRef, useState } from "react";
import { Link } from "react-router";
import { useAgents, useGoOnWithSteps } from "../../api/hooks";
import type { CompanyId, Occasion } from "../../api/types";
import { formatErrorMessage } from "../../lib/errors";
import { occasionWords, stepStateWords } from "../../lib/steps";
import { Pick } from "../agent/AgentLines";
import { InlineAlert } from "../ui";

/**
 * The steps of one occasion in a line, each with who does it, how it stands and its task, and Go
 * on when it stopped. `here` is the task whose page it stands on. Go on is one call per press.
 */
export function OccasionSteps({
  companyId,
  occasion,
  nameOf,
  here,
}: {
  companyId: CompanyId;
  occasion: Occasion;
  nameOf: (agentId: string) => string;
  here?: string;
}) {
  return (
    <div className="occasion" data-testid="occasion">
      <p className="occasion-say">{occasionWords(occasion)}</p>
      <ol className="occasion-line">
        {occasion.steps.map((step, index) => {
          const isHere = here !== undefined && step.task_id === here;
          const body = (
            <>
              <span className="occasion-who">
                {index + 1}. {nameOf(step.agent_id)}
              </span>
              <span className="occasion-state">
                {stepStateWords(step)}
                {step.task_number != null ? ` · task ${step.task_number}` : ""}
              </span>
            </>
          );
          return (
            <li key={index} data-state={step.state} aria-current={isHere ? "step" : undefined}>
              {step.task_id && !isHere ? (
                <Link to={`/tasks/${step.task_id}`} title={step.instructions || undefined}>
                  {body}
                </Link>
              ) : (
                <span className="occasion-here" title={step.instructions || undefined}>
                  {body}
                </span>
              )}
            </li>
          );
        })}
      </ol>
      {occasion.can_go_on ? <GoOn key={occasion.updated_at} companyId={companyId} occasion={occasion} nameOf={nameOf} /> : null}
    </div>
  );
}

/**
 * Go on, with a choice of who when the agent of the next step is gone. Once it is sent the button
 * stays as it is until the occasion itself changed (its key), so a second press sends nothing.
 */
function GoOn({
  companyId,
  occasion,
  nameOf,
}: {
  companyId: CompanyId;
  occasion: Occasion;
  nameOf: (agentId: string) => string;
}) {
  const agents = useAgents(companyId).data ?? [];
  const goOn = useGoOnWithSteps();
  const [agent, setAgent] = useState("");
  const [error, setError] = useState<string | null>(null);
  const sending = useRef(false);
  const next = occasion.steps[occasion.position + 1];

  async function press() {
    if (sending.current) return;
    if (occasion.needs_agent && !agent) {
      setError("Choose who does the next step.");
      return;
    }
    sending.current = true;
    setError(null);
    try {
      await goOn.mutateAsync({
        company_id: companyId,
        occasion_id: occasion.id,
        ...(occasion.needs_agent ? { agent_id: agent } : {}),
      });
    } catch (err) {
      setError(formatErrorMessage(err, "It could not go on."));
      sending.current = false;
    }
  }

  return (
    <div className="occasion-go">
      {occasion.needs_agent && next ? (
        <Pick
          aria-label={`Who does it in place of ${nameOf(next.agent_id)}`}
          value={agent}
          onChange={(e) => setAgent(e.target.value)}
          disabled={goOn.isPending}
        >
          <option value="">In place of {nameOf(next.agent_id)}…</option>
          {agents.map((a) => (
            <option key={a.id} value={a.id}>
              {a.name}
            </option>
          ))}
        </Pick>
      ) : null}
      <button type="button" className="btn" disabled={goOn.isPending} onClick={() => void press()}>
        {goOn.isPending ? "Going on…" : "Go on"}
      </button>
      {error ? <InlineAlert>{error}</InlineAlert> : null}
    </div>
  );
}
