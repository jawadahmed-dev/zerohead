package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.parts.Note

@Composable
internal fun SubAgentControlCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Sub-agent control", Lucide.Network) { current, enabled, save ->
        PolicySwitch("Managing agents have full control of the agents below them", "agents_full_subagent_control", current.subagentControl, enabled, save,
            "On: trusted managing agents can inspect subordinates, reparent or move teams, adjust fallback and workspace settings, manage connector grants, set subordinate or team budgets, start or stop runs, and list skills. Hiring and deleting still follow your Hiring settings. Agents on their own and low-trust agents never get them.",
            "Off: managing agents get the narrow tools only. Hiring and deleting still follow your Hiring settings. Turn an agent's own line on for an exception.",
        )
        val count = here.all.agents.value.orEmpty().count { it.fullSubagentControl != null && !it.independent && it.trust != "low" }
        if (count > 0) Note(if (count == 1) "1 agent overrides this setting on its own page."
            else "$count agents override this setting on their own page.")
    }
}
