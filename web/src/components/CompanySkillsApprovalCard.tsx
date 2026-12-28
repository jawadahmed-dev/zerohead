import { useState } from "react";
import { useCompanySettings, useUpdateCompanySettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasSkills } from "../api/serverInfo";
import { formatErrorMessage } from "../lib/errors";
import { SettingSwitch } from "./SettingLine";

/**
 * Settings: whether trusted agents' edits to company-wide `skills/` require owner approval
 * (`plan/33`, API level 34). Off by default.
 */
export function CompanySkillsApprovalCard() {
  const { activeCompanyId, connection } = useApi();
  const settings = useCompanySettings(activeCompanyId);
  const update = useUpdateCompanySettings();
  const [error, setError] = useState<string | null>(null);
  if (!activeCompanyId || !hasSkills(connection.server)) return null;
  const on = settings.data?.company_skills_need_approval;

  async function change(next: boolean) {
    if (!activeCompanyId || update.isPending) return;
    setError(null);
    try {
      await update.mutateAsync({ company_id: activeCompanyId, company_skills_need_approval: next });
    } catch (err) {
      setError(formatErrorMessage(err, "Could not save the setting."));
    }
  }

  return (
    <SettingSwitch
      anchor="company-skills"
      testId="company-skills-approval-card"
      id="company-skills-approval-switch"
      label="Require approval for company-wide skill edits"
      hint={
        on
          ? "On: a change to a skill of the whole company waits in your Inbox. A team's own skills change at once, with Undo."
          : "Off: agents you trust change them at once, with Undo. Agents with low trust always ask."
      }
      checked={on}
      disabled={update.isPending}
      error={error}
      onChange={(next) => void change(next)}
    />
  );
}
