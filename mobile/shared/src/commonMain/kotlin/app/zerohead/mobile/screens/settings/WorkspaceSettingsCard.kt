package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.Select
import kotlinx.serialization.json.put

@Composable
internal fun WorkspaceSettingsCard(here: Here, settings: Live<CompanySettings>) {
    CompanyPolicy(here, settings, "Worktrees and sandboxes", Lucide.GitBranch) { current, enabled, save ->
        Select("Default workspace mode for new git projects",
            listOf(Option("worktree", "Worktree (isolated per task)"), Option("in_place", "In place (shared folder)")),
            current.workspaceMode, { next -> save { put("default_workspace_mode", next) } }, enabled = enabled)
        PolicySwitch("Require a Docker or SSH sandbox for low-trust agents", "low_trust_requires_sandbox", current.lowTrustSandbox, enabled, save,
            "On: low-trust agents stay held on local projects until moved to a Docker or SSH project.",
            "Off: low-trust agents can run on local projects without a container or SSH host.",
        )
    }
}
