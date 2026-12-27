package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.parts.Hairline

@Composable
internal fun ConnectorsForAgentsCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Connectors for agents", Lucide.Plug) { current, enabled, save ->
        PolicySwitch("Granular connector control", "granular_connector_access", current.granular, enabled, save,
            "On: choose per-connector or per-agent access below and on each connector's page.",
            "Off (default): all agents can use every enabled connector and all its enabled tools (per-call approvals still ask).",
        )
        if (current.granular) {
            Hairline()
            PolicySwitch("Every agent can use every connector", "agents_use_all_connectors", current.allConnectors, enabled, save,
                "On: every agent can use every enabled connector without an explicit grant (an explicit grant narrows it, and per-call approvals still ask). An agent's own page can turn this off for that agent.",
                "Off: an agent sees and can call only the connectors you explicitly grant it. An agent's own page can turn this on for that agent.",
            )
        }
    }
}
