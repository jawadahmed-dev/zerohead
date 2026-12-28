import { useState } from "react";
import { useAgents, useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasSubagentControl } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings: whether managing agents get full sub-agent control by default (API level 51,
 * `plan/49`). It is the company's, so it is the same on this computer and through Connect.
 * An agent's own line on its page wins over this default.
 */
export function SubAgentControlCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const agents = useAgents(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<string | null>(null);
  if (!activeCompanyId || !hasSubagentControl(connection.server)) return null;
  const on = settings.data?.agents_full_subagent_control;
  const overrideCount = (agents.data ?? []).filter(
    (a) => a.full_subagent_control != null && !a.independent && a.trust !== "low",
  ).length;

  async function change(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, agents_full_subagent_control: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  return (
    <SettingSwitch
      anchor="subagent-control"
      testId="subagent-control-card"
      id="full-subagent-control-switch"
      label="Managing agents have full control of the agents below them"
      hint={
        <>
          {on
            ? "On: managers you trust can move agents and teams, start and stop their work, and set their budgets, apps and settings. Hiring and deleting follow your choices above."
            : "Off: managers give work and little more. An agent's own page can make an exception."}
          {overrideCount > 0
            ? ` ${overrideCount === 1 ? "1 agent overrides this setting on its own page." : `${overrideCount} agents override this setting on their own page.`}`
            : null}
        </>
      }
      checked={on}
      disabled={update.isPending}
      error={error}
      onChange={(next) => void change(next)}
    />
  );
}
