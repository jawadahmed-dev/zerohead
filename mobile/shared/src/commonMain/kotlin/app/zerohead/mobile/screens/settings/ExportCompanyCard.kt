package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.platform.rememberShareFile
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
@Composable
internal fun ExportCompanyCard(here: Here) {
    var open by remember(here.company.id) { mutableStateOf(false) }
    var shared by remember(here.company.id) { mutableStateOf<String?>(null) }
    SettingsCard("Company bundle", Lucide.PackageOpen, head = {
        Button("Export company…", icon = Lucide.Download) { shared = null; open = true }
    }) {
        Note("Download ${here.company.name} as a portable .zerohead.tar.gz template bundle (teams, agents, instructions, routines, budgets, skills, and memory). All secrets, connectors, local paths, and run history are stripped.")
        shared?.let { Note(if (Zh.desk) "Saved $it." else "Prepared $it.") }
    }
    if (!open) return
    var handoffs by remember { mutableStateOf(false) }
    var templates by remember { mutableStateOf(false) }
    var strict by remember { mutableStateOf(false) }
    val preview = rememberLive(here.computer, here.key("bundle-preview/${Triple(handoffs, templates, strict)}"), { false }) {
        here.api.settings.export(dryRun = true, handoffs, templates, strict)
    }
    val share = rememberShareFile()
    val work = rememberWork()
    val files = LocalDesk.current?.files?.takeIf { it.asks && here.onThisDisk }
    val blocked = strict && preview.value?.warnings?.isNotEmpty() == true
    Sheet("Export company bundle", { open = false }, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy) { open = false } },
        main = {
            MainButton(if (work.busy) "Preparing…" else if (Zh.desk) "Save the file…" else "Share .zerohead.tar.gz",
                enabled = !work.busy && !blocked && preview.value != null && preview.error == null,
            ) {
                work.run {
                    // On this disk the computer writes it itself, as large as it is.
                    if (files != null) {
                        val name = checkNotNull(preview.value).filename
                        val to = files.target("Save the company", name) ?: return@run
                        val path = if (to.endsWith(".tar.gz")) to else "$to.zerohead.tar.gz"
                        here.api.settings.export(dryRun = false, handoffs, templates, strict, path)
                        shared = path
                        open = false
                        return@run
                    }
                    val result = here.api.settings.export(dryRun = false, handoffs, templates, strict)
                    val bytes = Base64.decode(checkNotNull(result.archive) { "The computer did not send a company bundle." })
                    try { share(result.filename, bytes) } finally { bytes.fill(0) }
                    shared = result.filename
                    open = false
                }
            }
        },
    ) {
        Note("Secrets, API keys, connectors, project paths, and run history stay out.")
        Loaded(preview, "Scanning bundle…") { bundle ->
            val counts = bundle.preview
            Text("${counts.companyName} (${bundle.filename})")
            Facts(listOf(
                Fact("Includes", "${counts.agents.size} agents · ${counts.teams.size} teams · ${counts.routines.size} routines · ${counts.budgets.size} budgets · ${counts.memoryPages} memory pages", long = true),
                Fact("Stripped", "${bundle.stripped.secrets} secret keys · ${bundle.stripped.connectors} connectors · ${bundle.stripped.archived} archived agents · ${bundle.stripped.runtime} runtime rows", long = true),
            ))
            if (bundle.warnings.isNotEmpty()) {
                Label("${bundle.warnings.size} potential secret pattern(s) detected")
                bundle.warnings.take(6).forEach { warning -> Note("${warning.path}:${warning.line} (${warning.kind})") }
            }
        }
        Check("Include starter task templates", templates, { templates = it }, enabled = !work.busy)
        Check("Include handoff memory pages", handoffs, { handoffs = it }, enabled = !work.busy)
        Check("Block export if anything looks like a secret", strict, { strict = it }, enabled = !work.busy)
        if (blocked) Note("Strict mode blocks download until the secret warnings above are resolved or strict mode is turned off.")
    }
}
