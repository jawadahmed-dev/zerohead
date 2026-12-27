package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here

@Composable
internal fun CompanySkillsApprovalCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Company skills", Lucide.Sparkles) { current, enabled, save ->
        PolicySwitch("Require approval for company-wide skill edits", "company_skills_need_approval", current.skillsApproval, enabled, save,
            "On: edits that trusted agents make to company-wide skills/ wait in your Inbox for approval. Team skills still commit with one-click Undo.",
            "Off: trusted agents commit edits to company-wide skills/ directly, with git history and one-click Undo. Low-trust agents always propose changes.",
        )
    }
}
