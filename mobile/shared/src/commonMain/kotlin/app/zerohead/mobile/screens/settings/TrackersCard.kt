package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.TrackerSettingsChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.trackerSettings
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonObject

internal val trackerAuthOptions = listOf(Option("api_token", "API token"), Option("oauth_token", "OAuth token"))

@Composable
internal fun TrackersCard(here: Here) {
    val hasCompany = here.company.id.isNotEmpty()
    val enabled = hasCompany && here.levels.hasRemoteSettings
    val data = rememberLive(here.computer, here.key("settings-trackers"), TrackerSettingsChanges::list, ask = hasCompany) {
        here.api.trackerSettings.list().map { JsonObject(it - "webhook_path") }
    }
    var add by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var expanded by rememberSaveable(here.company.id) { mutableStateOf<String?>(null) }
    var paths by remember(here.computer, here.company.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val saved: (JsonObject) -> Unit = { result ->
        val id = result.objectAt("integration")?.word("id")
        if (id != null) {
            trackerWebhookPath(result)?.let { paths = paths + (id to it) }
            val clean = JsonObject(result - "webhook_path")
            val previous = data.value.orEmpty()
            data.value = if (previous.any { it.objectAt("integration")?.word("id") == id }) {
                previous.map { if (it.objectAt("integration")?.word("id") == id) clean else it }
            } else previous + clean
        }
    }
    SettingsCard("Project trackers", Lucide.Link2, head = {
        if (enabled) Button(if (add) "Close form" else "Connect tracker", icon = Lucide.Plus) { add = !add }
    }) {
        Note("Sync company work tasks directly with Linear or ClickUp. Personal todos never sync to trackers. Outbound writes wait in Approvals unless you switch an integration to Auto-sync.")
        if (!here.levels.hasRemoteSettings) {
            Note("Connect, edit, or sync project trackers on this computer itself. Remote sessions can view status and mappings, run saved-connection tests, and decide approvals.")
            Note(ON_THE_COMPUTER)
        }
        if (!hasCompany) Note("Create or select a company to connect Linear or ClickUp project trackers.")
        else {
            if (enabled && add) ConnectTrackerForm(here, { add = false }) { result ->
                saved(result)
                add = false
                expanded = result.objectAt("integration")?.word("id")
            }
            Loaded(data, "Loading project trackers…") { views ->
                if (views.isEmpty()) Note("No project trackers connected for this company yet.")
                views.forEach { view ->
                    val integration = view.objectAt("integration") ?: return@forEach
                    val id = integration.word("id") ?: return@forEach
                    key(id) {
                        TrackerRow(here, view, integration, id, enabled, expanded == id, paths[id],
                            onToggle = { expanded = if (expanded == id) null else id },
                            onDismiss = { paths = paths - id },
                            onSaved = saved,
                            onSync = data::refresh,
                            onDeleted = {
                                paths = paths - id
                                expanded = null
                                data.value = data.value.orEmpty().filterNot { it.objectAt("integration")?.word("id") == id }
                                data.refresh()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectTrackerForm(here: Here, onCancel: () -> Unit, onCreated: (JsonObject) -> Unit) {
    var provider by remember { mutableStateOf(trackerProviders.first()) }
    var auth by remember { mutableStateOf("api_token") }
    var name by remember { mutableStateOf("") }
    var tested by remember { mutableStateOf<String?>(null) }
    val secret = remember { TextFieldState() }
    val work = rememberWork()
    val test = rememberWork()
    val busy = work.busy || test.busy
    HoldRestart { name.isNotBlank() }
    val create: () -> Unit = {
        if (!busy && secret.text.isNotBlank()) {
            val token = secret.text.toString().trim()
            secret.edit { replace(0, length, "") }
            work.run { onCreated(here.api.trackerSettings.create(provider.id, auth, token, name.trim())) }
        }
    }
    Hairline()
    Field("Provider") {
        Select("Provider", trackerProviders.map { Option(it, it.name) }, provider, {
            provider = it; tested = null; secret.edit { replace(0, length, "") }
        }, enabled = !busy)
    }
    Field("Auth kind") {
        Select("Auth kind", trackerAuthOptions, auth, { auth = it; tested = null; secret.edit { replace(0, length, "") } }, enabled = !busy)
    }
    Field("Connection name (optional)", hint = "Defaults to the workspace name discovered from the provider.") {
        Input(name, { name = it }, "Connection name", placeholder = "e.g. ${provider.name} Engineering", enabled = !busy)
    }
    val authLabel = trackerAuthOptions.first { it.value == auth }.label
    Field(authLabel, hint = "${provider.credential} Sealed on the computer and never shown again.") {
        PasswordInput(secret, authLabel, enabled = !busy, onGo = create)
    }
    tested?.let { Note(it) }
    Trouble(work.error)
    Trouble(test.error)
    Actions {
        Button(if (test.busy) "Testing…" else "Test connection", enabled = !busy && secret.text.isNotBlank()) {
            val token = secret.text.toString().trim()
            secret.edit { replace(0, length, "") }
            test.run {
                tested = null
                tested = trackerWorkspaceWords("Connected to", here.api.trackerSettings.testNew(provider.id, auth, token))
            }
        }
        Button(if (work.busy) "Connecting…" else "Connect ${provider.name}", enabled = !busy && secret.text.isNotBlank(), onClick = create)
        PlainButton("Cancel", enabled = !busy, onClick = onCancel)
    }
}

@Composable
private fun TrackerRow(
    here: Here, view: JsonObject, tracker: JsonObject, id: String, canEdit: Boolean, expanded: Boolean,
    path: String?, onToggle: () -> Unit, onDismiss: () -> Unit, onSaved: (JsonObject) -> Unit,
    onSync: () -> Unit, onDeleted: () -> Unit,
) {
    val kind = tracker.word("kind").orEmpty()
    val provider = trackerProviders.firstOrNull { it.id == kind }
    val name = tracker.word("name").orEmpty()
    val enabled = view.flag("enabled")
    val sync = rememberWork()
    val test = rememberWork()
    var report by remember { mutableStateOf<String?>(null) }
    var verified by remember { mutableStateOf<String?>(null) }
    val status = when {
        sync.busy -> "Syncing"
        !enabled -> "Disabled"
        tracker.word("last_sync_status") == "ok" -> "Synced"
        tracker.word("last_sync_status") == "error" -> "Error"
        else -> "Idle"
    }
    Hairline()
    SettingRow(name, "${provider?.name ?: kind} · $status")
    val linked = view.number("linked_task_count") ?: 0
    val pending = view.number("pending_task_count") ?: 0
    val failed = view.number("failed_task_count") ?: 0
    val mode = if (tracker.word("sync_mode") == "auto_sync") "Auto-sync" else "Review before write (Approval queue)"
    val whenSynced = tracker.millis("last_synced_at")?.let { "Synced ${relativeTime(it, here.all.now)}" } ?: "Never synced"
    Note(listOfNotNull(
        "Workspace: ${tracker.word("workspace_name").orEmpty()}", mode, "$linked linked ${if (linked == 1) "task" else "tasks"}",
        "$pending waiting for approval".takeIf { pending > 0 }, "$failed failed".takeIf { failed > 0 }, whenSynced,
    ).joinToString(" · "))
    Actions {
        Button(if (sync.busy) "Syncing…" else "Sync now", enabled = canEdit && enabled && !sync.busy, icon = Lucide.RefreshCw) {
            sync.run {
                report = null
                val answer = here.api.trackerSettings.sync(id)
                onSync()
                answer.word("error")?.let { error(it) }
                report = trackerSyncWords(answer)
            }
        }
        PlainButton(if (test.busy) "Testing…" else "Test", enabled = enabled && !test.busy) {
            test.run { verified = trackerWorkspaceWords("Verified", here.api.trackerSettings.testSaved(id)) }
        }
        PlainButton(if (expanded) "Hide" else if (canEdit) "Configure" else "View mappings", icon = Lucide.SlidersHorizontal, onClick = onToggle)
    }
    tracker.word("last_error")?.let { Alert(it) }
    Trouble(sync.error)
    Trouble(test.error)
    (report ?: view.objectAt("last_report")?.let { "Last pass: ${trackerSyncWords(it)}" })?.let { Note(it) }
    verified?.let { Note(it) }
    if (path != null) {
        Label("One-time webhook path")
        Note("Save this path now. zerohead only shows it once.")
        Text(path)
        Actions {
            CopySetting("Copy path", path)
            PlainButton("Done", onClick = onDismiss)
        }
    }
    if (expanded) TrackerPolicyEditor(here, view, tracker, id, provider ?: trackerProviders.first(), canEdit, onSaved, onDeleted)
}

private fun trackerWorkspaceWords(action: String, data: JsonObject): String =
    "$action ${data.word("name").orEmpty()}${data.word("viewer_label")?.let { " ($it)" }.orEmpty()}."
