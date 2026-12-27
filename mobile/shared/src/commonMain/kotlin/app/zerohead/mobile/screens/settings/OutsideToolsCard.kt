package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here

@Composable
internal fun OutsideToolsCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Outside tools", Lucide.ShieldCheck) { current, enabled, save ->
        PolicySwitch("Ask me before outside tool calls", "outside_calls_need_approval", current.outsideApproval, enabled, save,
            "On: connector tools marked as needing approval ask you before running.",
            "Off: every granted connector tool runs at once without asking you for approval. Calls are still logged with their redaction and time limit, and pending approvals made before stay decidable.",
        )
    }
}
