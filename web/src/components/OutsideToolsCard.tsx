import { useState } from "react";
import { useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasComposioDirect } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings -> Outside tools (API level 27): whether connector tools marked as needing approval
 * ask the owner first or run immediately.
 */
export function OutsideToolsCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<string | null>(null);
  if (!activeCompanyId || !hasComposioDirect(connection.server)) return null;
  const on = settings.data?.outside_calls_need_approval;

  async function change(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, outside_calls_need_approval: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  return (
    <SettingSwitch
      anchor="outside-tools"
      testId="outside-tools-card"
      id="outside-calls-approval-switch"
      label="Ask me before outside tool calls"
      hint={
        on === false
          ? "Off: agents send and change things in your apps without asking you. What they did is still kept."
          : "On: an email, a calendar entry or an order waits for your yes, where the app's tool is marked for it."
      }
      checked={on}
      disabled={update.isPending}
      error={error}
      onChange={(next) => void change(next)}
    />
  );
}
