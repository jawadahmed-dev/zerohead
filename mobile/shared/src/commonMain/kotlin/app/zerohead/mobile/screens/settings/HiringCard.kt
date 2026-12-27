package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here

@Composable
internal fun HiringCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Hiring", Lucide.UserPlus) { current, enabled, save ->
        PolicySwitch("Agents hire without asking you", "agents_hire_without_approval", current.hire, enabled, save,
            "On: an agent that hires makes the new agent at once, and its introduction starts. Budgets still apply to every run.",
            "Off: each hire waits for your approval on Home, and the new agent starts paused.",
        )
        PolicySwitch("Managers delete agents below them without asking you", "agents_delete_without_approval", current.delete, enabled, save,
            "On: a manager that deletes an agent below it deletes it at once, for good.",
            "Off: each delete waits for your approval on Home.",
        )
    }
}
