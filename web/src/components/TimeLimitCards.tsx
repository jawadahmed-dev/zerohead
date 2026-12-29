import { useState } from "react";
import { useInstanceSettings, useUpdateInstanceSettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { canChangeSettings, hasTimeLimit } from "../api/serverInfo";
import { RunLimitCard } from "./RunLimitCard";
import { SettingSwitch } from "./SettingLine";
import { refusalWords } from "./UpdatesCard";

/**
 * Settings → General → Time limit of one run (`run_minutes`, API level 87). A run that has started
 * keeps the limit it started with.
 */
export function RunMinutesCard() {
  const { connection } = useApi();
  if (!hasTimeLimit(connection.server)) return null;
  return (
    <RunLimitCard
      id="time-limit"
      title="Time limit of one run"
      label="Minutes one run may take"
      note="A run is stopped at the limit. A new limit counts for runs that start after you save it."
      flag="--run-timeout-s"
      variable="ZEROHEAD_RUN_TIMEOUT_S"
      describe={(value) => `${value} ${value === 1 ? "minute" : "minutes"}`}
      read={(settings) => ({
        value: settings.run_minutes,
        defaultValue: settings.default_run_minutes,
        min: settings.min_run_minutes,
        max: settings.max_run_minutes,
        source: settings.run_minutes_source,
      })}
      params={(run_minutes) => ({ run_minutes })}
    />
  );
}

/** Settings → General → Continue by itself when time runs out (`continue_after_time_limit`). */
export function ContinueByItselfCard() {
  const { connection, hosted, isRemote } = useApi();
  const settings = useInstanceSettings();
  const update = useUpdateInstanceSettings();
  const [error, setError] = useState<string | null>(null);
  if (!hasTimeLimit(connection.server)) return null;
  const on = settings.data?.continue_after_time_limit;

  async function change(next: boolean) {
    if (update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ continue_after_time_limit: next });
    } catch (err) {
      setError(refusalWords(err));
    }
  }

  return (
    <SettingSwitch
      anchor="continue-by-itself"
      testId="continue-by-itself-card"
      id="continue-by-itself-switch"
      label="Continue by itself when time runs out"
      hint={
        on === false
          ? "Off: when a task runs out of time, you are asked in the Inbox."
          : "On: a task that runs out of time goes on once by itself. After that you are asked in the Inbox."
      }
      checked={on}
      disabled={update.isPending || !canChangeSettings({ connection, hosted, isRemote })}
      error={error}
      onChange={(next) => void change(next)}
    />
  );
}
