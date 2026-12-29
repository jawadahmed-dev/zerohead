import { useRef } from "react";
import { useContinueRun, useInbox } from "../api/hooks";
import type { CompanyId, InboxItem } from "../api/types";
import { usePress } from "./bots/handoffs/usePress";

/** The open question about work that ran out of time, by its task or by its run. */
export function useTimeLimitItem(
  companyId: CompanyId | null,
  about: { task: string } | { run: string },
): InboxItem | null {
  const items = useInbox(companyId).data?.items ?? [];
  return (
    items.find(
      (item) =>
        item.kind === "time_limit" &&
        item.done_at == null &&
        ("task" in about ? item.task_id === about.task : item.run_id === about.run),
    ) ?? null
  );
}

/**
 * **Continue** for work that ran out of time (`plan/57`). It is the owner's word and starts one run.
 * Each run can be continued once, so the same press from two devices starts one run too.
 */
export function ContinueWork({
  companyId,
  runId,
  main = false,
}: {
  companyId: CompanyId;
  runId: string;
  main?: boolean;
}) {
  const go = useContinueRun();
  const { busy, error, press } = usePress<"continue">();
  // It worked: the button is there a moment longer, until the question is gone.
  const went = useRef<string | null>(null);

  async function goOn() {
    if (went.current === runId) return;
    if (await press("continue", () => go.mutateAsync({ company_id: companyId, run_id: runId }))) went.current = runId;
  }

  return (
    <>
      <button
        type="button"
        className={main ? "btn btn-main" : "btn"}
        aria-disabled={busy !== null || undefined}
        onClick={() => void goOn()}
      >
        {busy ? "Continuing…" : "Continue"}
      </button>
      {error ? <p role="alert">{error}</p> : null}
    </>
  );
}
