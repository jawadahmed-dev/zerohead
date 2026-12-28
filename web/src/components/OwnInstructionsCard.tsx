import { useState } from "react";
import { useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasOwnInstructions } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings: whether agents may change their own instructions in any run (`plan/21`). It is the
 * company's, so it is the same on this computer and through Connect. An agent's own line wins.
 */
export function OwnInstructionsCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<string | null>(null);
  if (!activeCompanyId || !hasOwnInstructions(connection.server)) return null;
  const on = settings.data?.agents_edit_own_instructions;

  async function change(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, agents_edit_own_instructions: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  return (
    <SettingSwitch
      anchor="instructions"
      testId="own-instructions-card"
      id="own-instructions-switch"
      label="Agents can change their own instructions"
      hint={`${
        on
          ? "On: they may do it at any time, also after you edited them. Each change says who wrote it and when."
          : "Off: an agent writes them only when it starts, and never over yours."
      } An agent's own page can set it differently.`}
      checked={on}
      disabled={update.isPending}
      error={error}
      onChange={(next) => void change(next)}
    />
  );
}
