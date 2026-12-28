import { useState } from "react";
import { ChartNoAxesColumn } from "lucide-react";
import { useTelemetryPreview, useTelemetryStatus, useUpdateTelemetry } from "../api/hooks";
import { useApi } from "../api/provider";
import { canChangeSettings, hasTelemetry } from "../api/serverInfo";
import type { TelemetryUpdateParams } from "../api/types";
import { formatErrorMessage } from "../lib/errors";
import { Button, Card, InlineAlert } from "./ui";

/** Settings → General → Usage statistics (`plan/54`): the switch, and the exact message. */
export function TelemetryCard() {
  const { connection, hosted, isRemote } = useApi();
  const status = useTelemetryStatus();
  const update = useUpdateTelemetry();
  const [open, setOpen] = useState(false);
  const current = status.data;
  const sends = Boolean(current?.enabled && !current.why_not);
  const preview = useTelemetryPreview(open && sends);
  if (!hasTelemetry(connection.server)) return null;
  const mayChange = canChangeSettings({ connection, hosted, isRemote });
  const change = (params: TelemetryUpdateParams) => {
    if (!update.isPending) update.mutate(params);
  };

  return (
    <Card id="usage-statistics" className="space-y-3 p-4" data-testid="telemetry-card">
      <h2 className="flex items-center gap-2 text-sm font-semibold text-[var(--text)]">
        <ChartNoAxesColumn className="h-4 w-4 text-[var(--text-muted)]" aria-hidden="true" />
        Usage statistics
      </h2>
      {update.isError ? (
        <InlineAlert className="text-sm">{formatErrorMessage(update.error, "Could not save the setting.")}</InlineAlert>
      ) : null}
      <label className="line-switch" htmlFor="telemetry-switch">
        <input
          id="telemetry-switch"
          type="checkbox"
          role="switch"
          aria-label="Send usage statistics"
          checked={current?.enabled ?? false}
          disabled={!current || !mayChange || update.isPending}
          onChange={(event) => change({ enabled: event.target.checked })}
        />
        <span className="line-track" aria-hidden="true" />
        <span className="text-sm text-[var(--text)]">Send usage statistics</span>
      </label>
      <p className="text-xs text-[var(--text-secondary)]">
        Once a day, a small message helps us see how zerohead is used: counts of your agents, tasks and runs, which
        parts are set up, the version, your system and country, and a random ID. It never holds names, messages,
        memory, file paths, email addresses or passwords. Turning this off also deletes the ID from this computer.
      </p>
      {current?.why_not ? <p className="text-xs text-[var(--text-secondary)]">{current.why_not}</p> : null}
      {sends ? (
        <details onToggle={(event) => setOpen(event.currentTarget.open)}>
          <summary className="min-h-11 cursor-pointer py-3 text-xs text-[var(--text-secondary)] hover:text-[var(--text)] sm:min-h-0 sm:py-1">
            See what is sent
          </summary>
          <div className="space-y-2 pt-1">
            {preview.data?.message ? (
              <pre
                data-testid="telemetry-message"
                className="max-h-72 overflow-auto rounded-lg border border-[var(--border)] bg-[var(--surface-subtle)] p-3 font-mono text-xs text-[var(--text)]"
              >
                {JSON.stringify(preview.data.message, null, 2)}
              </pre>
            ) : (
              <p className="text-xs text-[var(--text-secondary)]">
                {preview.isError ? "Could not read it." : "Loading."}
              </p>
            )}
            {mayChange ? (
              <Button size="sm" disabled={update.isPending} onClick={() => change({ new_id: true })}>
                Make a new ID
              </Button>
            ) : null}
          </div>
        </details>
      ) : null}
    </Card>
  );
}
