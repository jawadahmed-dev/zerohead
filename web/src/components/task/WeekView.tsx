import { Check, Plus } from "lucide-react";
import { useMemo, useRef, useState } from "react";
import { Link, useNavigate } from "react-router";
import {
  useAgents,
  useCreateRoutine,
  useKnownAgents,
  usePauseRoutine,
  useResumeRoutine,
  useRoutines,
  useRunRoutineNow,
} from "../../api/hooks";
import type { CompanyId, Routine } from "../../api/types";
import { formatErrorMessage } from "../../lib/errors";
import { browserZone, scheduleWords } from "../../lib/routines";
import { agentDisplayName } from "../../lib/team";
import { useNow } from "../../lib/useNow";
import { dayAndTime, weekOf, type WeekItem } from "../../lib/week";
import { AgentFace } from "../AgentFace";
import { ConfirmSheet } from "../ConfirmSheet";
import { NewRoutineSheet } from "../routines/NewRoutineSheet";
import { ErrorState } from "../ui";
import "./week.css";

const clock = (at: number) => new Date(at).toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" });
/** The schedule, with its zone when that has another clock than this device. */
const regular = (routine: Routine) =>
  `${scheduleWords(routine.schedule)}${routine.schedule.kind !== "every_hours" && routine.time_zone !== browserZone() ? ` (${routine.time_zone.replace(/_/g, " ")} time)` : ""}`;
const PAST = { made: "Done", open: "Not finished yet", skipped: "Left out this time" } as const;

/** Tasks, Every week (plan/56): what the team does by itself on each of the next seven days. */
export function WeekView({ companyId }: { companyId: CompanyId }) {
  const routines = useRoutines(companyId);
  const agents = useAgents(companyId).data ?? [];
  const known = useKnownAgents(companyId).data;
  const create = useCreateRoutine();
  const pause = usePauseRoutine();
  const resume = useResumeRoutine();
  const runNow = useRunRoutineNow();
  const navigate = useNavigate();
  const now = useNow(true, 30_000);
  const [creating, setCreating] = useState(false);
  const [asking, setAsking] = useState<Routine | null>(null);
  const [said, setSaid] = useState<{ words: string; task?: string; bad?: boolean } | null>(null);
  // Pause and Resume are sent once per press.
  const switching = useRef(false);
  const list = routines.data;
  const week = useMemo(() => weekOf(list ?? [], now), [list, now]);
  const next = useMemo(
    () =>
      [...(list ?? [])].sort(
        (a, b) => Number(a.paused) - Number(b.paused) || (a.next_due_at ?? Infinity) - (b.next_due_at ?? Infinity),
      ),
    [list],
  );
  const agentOf = (id: string) => {
    const agent = known?.find((one) => one.id === id);
    return agent ? agentDisplayName(agent) : "an agent";
  };

  async function toggle(routine: Routine) {
    if (switching.current) return;
    switching.current = true;
    setSaid(null);
    try {
      await (routine.paused ? resume : pause).mutateAsync({ company_id: companyId, routine_id: routine.id });
    } catch (error) {
      setSaid({ words: formatErrorMessage(error, routine.paused ? "It could not be resumed." : "It could not be paused."), bad: true });
    } finally {
      switching.current = false;
    }
  }

  if (routines.isError) {
    return <ErrorState message="Could not load what is regular." onRetry={() => void routines.refetch()} />;
  }
  return (
    <>
      <div className="week-acts">
        <button type="button" className="btn" onClick={() => setCreating(true)}>
          <Plus className="icon" aria-hidden="true" />
          Add something regular
        </button>
      </div>
      {said ? (
        <p className="week-said" role={said.bad ? "alert" : "status"}>
          {said.words} {said.task ? <Link to={`/tasks/${said.task}`}>Open</Link> : null}
        </p>
      ) : null}
      {!list ? (
        <p className="home-note">Loading.</p>
      ) : list.length === 0 ? (
        <p className="home-note">
          Nothing is regular yet. Your team can do something by itself, such as a look at the news every morning.
        </p>
      ) : (
        <>
          <ol className="week" aria-label="The next seven days">
            {week.map(({ start, items }, i) => {
              const date = new Date(start);
              return (
                <li key={start} className="week-day" data-today={i === 0 || undefined} data-empty={items.length === 0 || undefined}>
                  <h2>
                    <time dateTime={`${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`}>
                      {date.toLocaleDateString("en-GB", { weekday: "short" })} {date.getDate()}
                    </time>
                    {i === 0 ? <small>Today</small> : null}
                  </h2>
                  {items.length > 0 ? (
                    <ul>
                      {items.map((item) => (
                        <Item key={`${item.routine.id}:${item.at}`} item={item} agent={agentOf(item.routine.agent_id)} />
                      ))}
                    </ul>
                  ) : (
                    <p>Nothing</p>
                  )}
                </li>
              );
            })}
          </ol>
          <section aria-labelledby="week-next">
            <h2 className="label" id="week-next">Next up</h2>
            <ul className="week-next">
              {next.map((routine) => (
                <li key={routine.id}>
                  <AgentFace id={routine.agent_id} name={agentOf(routine.agent_id)} mood={routine.paused ? "sleep" : "idle"} />
                  <div className="week-next-text">
                    <Link to={`/routines/${routine.id}`}>{routine.title}</Link>
                    <p>
                      {routine.paused
                        ? `Paused. ${regular(routine)}`
                        : routine.next_due_at === undefined
                          ? regular(routine)
                          : `${dayAndTime(routine.next_due_at, now)}. ${regular(routine)}`}
                    </p>
                  </div>
                  <div className="slip-acts">
                    <button
                      type="button"
                      className="btn btn-plain"
                      aria-label={`${routine.paused ? "Resume" : "Pause"} ${routine.title}`}
                      disabled={pause.isPending || resume.isPending}
                      onClick={() => void toggle(routine)}
                    >
                      {routine.paused ? "Resume" : "Pause"}
                    </button>
                    <button type="button" className="btn" aria-label={`Do it now: ${routine.title}`} onClick={() => setAsking(routine)}>
                      Do it now
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          </section>
        </>
      )}

      <ConfirmSheet
        open={asking !== null}
        title={asking ? `Give ${agentOf(asking.agent_id)} this task now?` : ""}
        body={
          asking
            ? `It makes one task, "${asking.title}", and wakes ${agentOf(asking.agent_id)} once. Nothing is made while the last one is still open, or within an hour of it.`
            : ""
        }
        action="Make the task"
        onClose={() => setAsking(null)}
        onConfirm={async () => {
          const { task } = await runNow.mutateAsync({ company_id: companyId, routine_id: asking!.id });
          setAsking(null);
          setSaid({ words: `${agentOf(asking!.agent_id)} has it now, as task ${task.number}.`, task: task.id });
        }}
      />
      <NewRoutineSheet
        open={creating}
        onOpenChange={setCreating}
        companyId={companyId}
        agents={agents}
        onCreate={(params) => create.mutateAsync(params)}
        onCreated={(routine) => {
          setCreating(false);
          void navigate(`/routines/${routine.id}`);
        }}
      />
    </>
  );
}

function Item({ item: { routine, at, hours, past }, agent }: { item: WeekItem; agent: string }) {
  return (
    <li data-past={past} data-paused={routine.paused || undefined}>
      <Link to={`/routines/${routine.id}`}>
        <span className="week-when">
          <AgentFace id={routine.agent_id} name={agent} mood={routine.paused ? "sleep" : past === "made" ? "done" : "idle"} small />
          <span className="sr-only">{agent}, </span>
          {hours ? (hours === 1 ? "Every hour" : `Every ${hours} h`) : clock(at)}
          {past === "made" ? <Check className="icon" aria-hidden="true" /> : null}
        </span>
        <span className="week-title">{routine.title}</span>
        {routine.paused ? <small>Paused</small> : past ? <small className={past === "made" ? "sr-only" : undefined}>{PAST[past]}</small> : null}
      </Link>
    </li>
  );
}
