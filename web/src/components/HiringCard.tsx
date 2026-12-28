import { useState } from "react";
import { useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasDeleteWithoutApproval, hasHireWithoutApproval } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings: whether agents hire without the owner's approval (API level 25). It is the
 * company's, so it is the same on this computer and through Connect.
 */
export function HiringCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<{ of: "hire" | "delete"; words: string } | null>(null);
  if (!activeCompanyId || !hasHireWithoutApproval(connection.server)) return null;
  const on = settings.data?.agents_hire_without_approval;
  const deleting = hasDeleteWithoutApproval(connection.server);
  const deleteOn = settings.data?.agents_delete_without_approval;

  async function change(
    next: Partial<{ agents_hire_without_approval: boolean; agents_delete_without_approval: boolean }>,
  ) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, ...next });
    } catch (err) {
      setError({
        of: "agents_hire_without_approval" in next ? "hire" : "delete",
        words: formatErrorMessage(err, "Could not save the setting."),
      });
    }
  }

  return (
    <div id="hiring" className="setting-lines" data-testid="hiring-card">
      <SettingSwitch
        id="hire-without-approval-switch"
        label="Agents hire without asking you"
        hint={
          on
            ? "On: a new agent is made at once and starts to introduce itself. Budgets still apply."
            : "Off: each hire waits for your approval on Today, and the new agent starts paused."
        }
        checked={on}
        disabled={update.isPending}
        error={error?.of === "hire" ? error.words : null}
        onChange={(next) => void change({ agents_hire_without_approval: next })}
      />
      {deleting ? (
        <SettingSwitch
          id="delete-without-approval-switch"
          label="Managers delete agents below them without asking you"
          hint={
            deleteOn
              ? "On: a manager deletes an agent below it at once, for good."
              : "Off: each delete waits for your approval on Today."
          }
          checked={deleteOn}
          disabled={update.isPending}
          error={error?.of === "delete" ? error.words : null}
          onChange={(next) => void change({ agents_delete_without_approval: next })}
        />
      ) : null}
    </div>
  );
}
