package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here

@Composable
internal fun OwnInstructionsCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Instructions", Lucide.PenLine) { current, enabled, save ->
        PolicySwitch("Agents can change their own instructions", "agents_edit_own_instructions", current.editInstructions, enabled, save,
            "On: an agent may rewrite its instructions in any run, also after you edited them. Each change says which agent wrote it and when. An agent's own page can set it differently for that agent.",
            "Off: an agent writes its instructions only during its introduction, and never over yours. An agent's own page can set it differently for that agent.",
        )
    }
}
