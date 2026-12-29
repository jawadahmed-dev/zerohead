import { ArrowDown, ArrowUp, Plus, X } from "lucide-react";
import type { Agent, NextStep } from "../../api/types";
import { MAX_NEXT_STEPS, moveStep } from "../../lib/steps";
import { useInSheet } from "../sheetSlot";
import { Pick } from "../agent/AgentLines";
import { PickSelect } from "../ticket";
import { Textarea } from "../ui";

/**
 * What follows a task, set up in sentences: "Then Bo does this". One line of steps, moved up and
 * down with buttons, so it works with a keyboard and on a phone. It only holds the draft.
 */
export function StepsField({
  id,
  steps,
  set,
  agents,
  nameOf,
  busy,
}: {
  id: string;
  steps: NextStep[];
  set: (steps: NextStep[]) => void;
  agents: Agent[];
  /** The name of an agent that is not in `agents` any more. */
  nameOf: (agentId: string) => string;
  busy: boolean;
}) {
  const inSheet = useInSheet();
  const change = (index: number, patch: Partial<NextStep>) =>
    set(steps.map((step, i) => (i === index ? { ...step, ...patch } : step)));
  // The agent after the last one, because somebody else usually takes over.
  const last = steps[steps.length - 1]?.agent_id;
  const add = () =>
    set([...steps, { agent_id: (agents.find((a) => a.id !== last) ?? agents[0])?.id ?? "", instructions: "" }]);
  const Choice = inSheet ? PickSelect : Pick;

  return (
    <div className="steps-edit" id={id} role="group" aria-label="What follows">
      {steps.length > 0 ? (
        <ol className="steps-list">
          {steps.map((step, index) => {
            const number = index + 2;
            return (
              <li key={index} className="steps-item">
                <div className="steps-who">
                  <label htmlFor={`${id}-${index}-agent`}>Then</label>
                  <Choice
                    id={`${id}-${index}-agent`}
                    aria-label={`Who does step ${number}`}
                    value={step.agent_id}
                    onChange={(e) => change(index, { agent_id: e.target.value })}
                    disabled={busy}
                  >
                    {agents.some((a) => a.id === step.agent_id) ? null : (
                      <option value={step.agent_id}>{step.agent_id ? nameOf(step.agent_id) : "Choose…"}</option>
                    )}
                    {agents.map((a) => (
                      <option key={a.id} value={a.id}>
                        {a.name}
                      </option>
                    ))}
                  </Choice>
                  <span className="steps-acts">
                    <button
                      type="button"
                      aria-label={`Move step ${number} up`}
                      disabled={busy || index === 0}
                      onClick={() => set(moveStep(steps, index, -1))}
                    >
                      <ArrowUp aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label={`Move step ${number} down`}
                      disabled={busy || index === steps.length - 1}
                      onClick={() => set(moveStep(steps, index, 1))}
                    >
                      <ArrowDown aria-hidden="true" />
                    </button>
                    <button
                      type="button"
                      aria-label={`Remove step ${number}`}
                      disabled={busy}
                      onClick={() => set(steps.filter((_, i) => i !== index))}
                    >
                      <X aria-hidden="true" />
                    </button>
                  </span>
                </div>
                <Textarea
                  id={`${id}-${index}-what`}
                  aria-label={`What step ${number} should do`}
                  rows={2}
                  placeholder="does this: check the text for mistakes and correct it."
                  value={step.instructions}
                  onChange={(e) => change(index, { instructions: e.target.value })}
                  disabled={busy}
                />
              </li>
            );
          })}
        </ol>
      ) : null}
      {steps.length < MAX_NEXT_STEPS ? (
        <button type="button" className="steps-add" disabled={busy || agents.length === 0} onClick={add}>
          <Plus aria-hidden="true" />
          Add a step
        </button>
      ) : (
        <p className="steps-full">That is the most: {MAX_NEXT_STEPS} steps can follow.</p>
      )}
    </div>
  );
}

/** The steps as sentences. Spans, because a page draws them inside the button that opens the line. */
export function StepsShown({ steps, nameOf }: { steps: readonly NextStep[]; nameOf: (agentId: string) => string }) {
  return (
    <span className="steps-shown">
      {steps.map((step, index) => (
        <span key={index}>
          Then <b>{nameOf(step.agent_id)}</b>: {step.instructions}
        </span>
      ))}
    </span>
  );
}
