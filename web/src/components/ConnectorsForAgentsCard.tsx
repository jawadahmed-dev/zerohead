import { useState } from "react";
import { useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasAllConnectors, hasConnectorToolControls } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings: connector access policy for agents.
 * At API level >= 41 (`plan/41`): primary switch **Granular connector control** (off by default:
 * all agents can use every enabled connector and all its enabled tools). Turning it on reveals
 * **Every agent can use every connector** and per-agent/per-tool grants on connector pages.
 * Below API level 41 (levels 26..40): keeps the original **Every agent can use every connector**
 * switch directly.
 */
export function ConnectorsForAgentsCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<string | null>(null);
  if (!activeCompanyId || !hasAllConnectors(connection.server)) return null;
  const supportsGranular = hasConnectorToolControls(connection.server);
  const granular = settings.data?.granular_connector_access;
  const on = settings.data?.agents_use_all_connectors;

  async function changeAll(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, agents_use_all_connectors: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  async function changeGranular(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, granular_connector_access: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  const all = (
    <SettingSwitch
      id="all-connectors-switch"
      label="Every agent can use every connector"
      hint={
        on
          ? "On: every agent uses every app that is on, unless you narrowed it. An agent's own page can turn this off."
          : "Off: an agent uses only the apps you gave it. An agent's own page can turn this on."
      }
      checked={on}
      disabled={update.isPending}
      error={supportsGranular ? null : error}
      onChange={(next) => void changeAll(next)}
    />
  );
  return (
    <div id="connectors" className="setting-lines" data-testid="connectors-for-agents-card">
      {supportsGranular ? (
        <SettingSwitch
          id="granular-connector-access-switch"
          label="Granular connector control"
          hint={
            granular
              ? "On: you choose who uses which app, here and on the app's own page."
              : "Off: every agent uses every app that is on. What needs your approval still asks."
          }
          checked={granular}
          disabled={update.isPending}
          error={error}
          onChange={(next) => void changeGranular(next)}
        />
      ) : null}
      {!supportsGranular || granular ? all : null}
    </div>
  );
}
