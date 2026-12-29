package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.zerohead.mobile.data.trackerSettings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val trackerSyncModes = listOf(
    Triple("approval_required", "Review before write (Approval queue) — recommended", "Status changes and task comments (from you and agents) wait in Approvals before writing to Linear or ClickUp."),
    Triple("auto_sync", "Auto-sync", "Push status transitions and all non-system task comments (owner and agent comments) automatically with a full Activity audit trail."),
)

private data class TrackerDraft(
    val name: String,
    val mode: String,
    val pull: Boolean,
    val pushStatus: Boolean,
    val pushComments: Boolean,
    val poll: String,
    val minutes: Boolean,
    val webhook: Boolean,
    val auth: String,
    val mappings: List<JsonObject>,
    val statuses: List<JsonObject>,
) {
    val anyDirection: Boolean get() = pull || pushStatus || pushComments
}

@Composable
internal fun TrackerPolicyEditor(
    here: Here, view: JsonObject, tracker: JsonObject, id: String, provider: TrackerProvider, canEdit: Boolean,
    onSaved: (JsonObject) -> Unit, onDeleted: () -> Unit,
) {
    val period = tracker.number("poll_interval_s") ?: 120
    val minutes = period >= 60 && period % 60 == 0
    val initial = TrackerDraft(
        name = tracker.word("name").orEmpty(),
        mode = tracker.word("sync_mode") ?: "approval_required",
        pull = tracker.flag("pull_enabled"),
        pushStatus = tracker.flag("push_status_enabled"),
        pushComments = tracker.flag("push_comments_enabled"),
        poll = (if (minutes) period / 60 else period).toString(),
        minutes = minutes,
        webhook = tracker.flag("webhook_enabled"),
        auth = tracker.word("auth_kind") ?: "api_token",
        mappings = view.objects("mappings").map(::trackerMappingInput),
        statuses = tracker.objects("status_map"),
    )
    var draft by remember(initial) { mutableStateOf(initial) }
    val credential = remember(initial) { TextFieldState() }
    val signingSecret = remember(initial) { TextFieldState() }
    var discovered by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var containerId by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val work = rememberWork()
    val discovery = rememberWork()
    val editing = canEdit && !work.busy && !discovery.busy
    val enabled = view.flag("enabled")
    val mappedIds = draft.mappings.mapNotNull { it.word("external_container_id") }.toSet()
    val unmapped = discovered.filterNot { it.word("id") in mappedIds }
    val states = trackerStateChoices(discovered.filter { it.word("id") in mappedIds }.ifEmpty { discovered }, draft.statuses)
    val pollSeconds = trackerPollSeconds(draft.poll, draft.minutes)
    val statusChanged = !trackerSameStatusRows(draft.statuses, initial.statuses)
    val mappingChanged = !trackerSameMappings(draft.mappings, initial.mappings)
    val credentialChanged = credential.text.isNotBlank()
    val dirty = draft.copy(
        name = draft.name.trim().ifEmpty { initial.name },
        poll = initial.poll, minutes = initial.minutes, statuses = initial.statuses, mappings = initial.mappings,
    ) != initial || mappingChanged || statusChanged || pollSeconds != period || credentialChanged || signingSecret.text.isNotBlank()
    val dropsPending = statusChanged || mappingChanged || credentialChanged ||
        draft.pushStatus != initial.pushStatus || draft.pushComments != initial.pushComments

    val save: () -> Unit = {
        if (editing) {
            notice = null
            problem = when {
                pollSeconds == null -> "Polling interval must be between 30 seconds and 60 minutes (3,600 seconds)."
                draft.webhook && !draft.pull -> "Turn on Pull inbound tickets before enabling webhooks."
                draft.webhook && !tracker.flag("has_webhook_secret") && signingSecret.text.isBlank() ->
                    "Enter a webhook signing secret before enabling webhooks."
                else -> null
            }
            if (problem == null) {
                val token = credential.text.toString().trim()
                val secret = signingSecret.text.toString().trim()
                credential.edit { replace(0, length, "") }
                signingSecret.edit { replace(0, length, "") }
                work.run {
                    onSaved(here.api.trackerSettings.update(id) {
                        put("name", draft.name.trim().ifEmpty { initial.name })
                        put("enabled", draft.anyDirection)
                        put("sync_mode", draft.mode)
                        put("poll_interval_s", checkNotNull(pollSeconds))
                        if (draft.pull != initial.pull) put("pull_enabled", draft.pull)
                        if (draft.pushStatus != initial.pushStatus) put("push_status_enabled", draft.pushStatus)
                        if (draft.pushComments != initial.pushComments) put("push_comments_enabled", draft.pushComments)
                        if (statusChanged) put("status_map", JsonArray(draft.statuses))
                        if (mappingChanged) put("mappings", JsonArray(draft.mappings))
                        put("webhook_enabled", draft.anyDirection && draft.pull && draft.webhook)
                        if (secret.isNotEmpty()) put("webhook_secret", secret)
                        if (token.isNotEmpty()) {
                            put("credential", token)
                            put("auth_kind", draft.auth)
                        }
                    })
                    notice = "Tracker settings saved."
                }
            }
        }
    }

    Hairline()
    if (!canEdit) Note("Viewing saved configuration. Edit mappings, credentials, or webhooks on this computer itself.")
    Label("Workspace & container mappings")
    Button(if (discovery.busy) "Discovering…" else "Discover", enabled = enabled && !discovery.busy && !work.busy) {
        discovery.run {
            notice = null
            discovered = here.api.trackerSettings.discover(id)
            containerId = discovered.firstOrNull { it.word("id") !in mappedIds }?.word("id").orEmpty()
            notice = if (discovered.isEmpty()) "No containers returned by this workspace."
                else "Discovered ${discovered.size} ${if (discovered.size == 1) "container" else "containers"}."
        }
    }
    if (canEdit) Field("Display name") { Input(draft.name, { draft = draft.copy(name = it) }, "Display name", enabled = editing) }
    if (canEdit && unmapped.isNotEmpty()) {
        val options = unmapped.mapNotNull { target ->
            target.word("id")?.let { Option(it, "${trackerContainerPath(target)} (${target.word("kind")})") }
        }
        val chosen = options.firstOrNull { it.value == containerId } ?: options.firstOrNull()
        if (chosen != null) {
            Select("Select ${provider.container.lowercase()} to map", options, chosen.value, { containerId = it }, enabled = editing)
            Button("Add mapping", icon = Lucide.Plus, enabled = editing) {
                val target = unmapped.first { it.word("id") == chosen.value }
                draft = draft.copy(mappings = draft.mappings + buildJsonObject {
                    put("external_container_id", chosen.value)
                    put("external_container_name", trackerContainerPath(target))
                    put("external_container_kind", target.word("kind").orEmpty())
                    put("default_priority", "medium")
                })
                containerId = ""
            }
        }
    }
    if (draft.mappings.isEmpty()) Note("No ${provider.container.lowercase()}s mapped yet. Click Discover to load containers from ${provider.name}.")
    draft.mappings.forEachIndexed { index, mapping ->
        val external = mapping.word("external_container_id").orEmpty()
        key(external) {
            TrackMapping(here, mapping, discovered.firstOrNull { it.word("id") == external }, canEdit, editing,
                onChange = { replacement -> draft = draft.copy(mappings = draft.mappings.mapIndexed { at, row -> if (at == index) replacement else row }) },
                onRemove = { draft = draft.copy(mappings = draft.mappings.filterIndexed { at, _ -> at != index }) },
            )
        }
    }

    Hairline()
    Label("Status mapping")
    Note("Default bidirectional map for ${provider.name} states. Use per-container status overrides above when mapped teams or lists have distinct workflows.")
    if (states.isEmpty()) Note("Click Discover above to load available states.")
    TrackerStatusMap(draft.statuses, states, "Not mapped", canEdit, editing) { draft = draft.copy(statuses = it) }

    Hairline()
    Label("Outbound write policy")
    trackerSyncModes.forEach { (mode, label, detail) ->
        Choice(label, detail, draft.mode == mode, editing) { draft = draft.copy(mode = mode) }
    }
    Label("Sync directions & polling")
    Check("Pull inbound tickets", draft.pull, { draft = draft.copy(pull = it, webhook = it && draft.webhook) }, enabled = editing)
    Check("Push status transitions", draft.pushStatus, { draft = draft.copy(pushStatus = it) }, enabled = editing)
    Check("Push task comments (all non-system comments from you and agents)", draft.pushComments, { draft = draft.copy(pushComments = it) }, enabled = editing)
    if (!draft.anyDirection) Note("With all sync directions off, this tracker stays paused and webhooks are off.")
    Field("Polling interval", hint = "Between 30 seconds and 60 minutes (default 2 minutes).") {
        Input(draft.poll, { draft = draft.copy(poll = it) }, "Polling interval", enabled = editing, options = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Select("Polling interval unit", listOf(Option(false, "seconds"), Option(true, "minutes")), draft.minutes,
            { draft = draft.copy(minutes = it) }, enabled = editing)
    }

    Hairline()
    Label("Optional signed webhooks")
    Note("Polling works behind NAT with no public port. Turn on webhooks only if you forward signed ${provider.webhookHeader} deliveries to the computer.")
    Check("Accept signed webhook hints to trigger an immediate pull", draft.webhook, { draft = draft.copy(webhook = it) },
        enabled = editing && draft.pull)
    tracker.word("webhook_path_hint")?.let { SettingRow("Path hint (display only)", it) }
    if (canEdit) {
        val signingLabel = if (tracker.flag("has_webhook_secret")) "Replace webhook signing secret (optional)" else "Webhook signing secret"
        Field(signingLabel, hint = "Saving a new secret also generates a fresh one-time webhook path.") {
            PasswordInput(signingSecret, signingLabel, enabled = editing, onGo = save)
        }
        Button("Rotate webhook path", enabled = editing && !dirty, icon = Lucide.KeyRound) {
            work.run {
                onSaved(here.api.trackerSettings.update(id) { put("rotate_webhook_token", true) })
                notice = "Webhook path rotated."
            }
        }
        if (dirty) Note("Save or discard pending edits before rotating the webhook path.")
        Hairline()
        Label("Rotate credential (optional)")
        Field("Auth kind") {
            Select("Auth kind", trackerAuthOptions, draft.auth, { draft = draft.copy(auth = it) }, enabled = editing)
        }
        Field("New token", hint = "Leave blank to keep current token") {
            PasswordInput(credential, "New token", enabled = editing, onGo = save)
        }
        if (dropsPending) {
            val count = view.number("pending_task_count") ?: 0
            Note(if (count > 0) "Saving changes to credentials, mappings, status maps, or push directions will revoke $count pending tracker ${if (count == 1) "approval" else "approvals"}."
                else "Saving changes to credentials, mappings, status maps, or push directions revokes any queued outbound tracker writes.")
        }
    }
    Trouble(problem)
    Trouble(work.error)
    Trouble(discovery.error)
    notice?.let { Note(it) }
    if (canEdit) Actions {
        Button(if (work.busy) "Saving…" else "Save settings", enabled = editing, onClick = save)
        app.zerohead.mobile.desktop.HoldRestart { dirty }
        if (dirty) PlainButton("Discard changes", enabled = editing) {
            draft = initial
            credential.edit { replace(0, length, "") }
            signingSecret.edit { replace(0, length, "") }
            problem = null
            notice = null
        }
        Button("Remove tracker", enabled = editing, icon = Lucide.Trash2) { deleting = true }
    }
    if (deleting && canEdit) ConfirmSheet("Remove ${initial.name}?", "Local zerohead tasks stay intact.", "Confirm remove", { deleting = false }, calm = true) {
        here.api.trackerSettings.delete(id)
        deleting = false
        onDeleted()
    }
}

@Composable
private fun TrackMapping(
    here: Here, mapping: JsonObject, container: JsonObject?, mayChange: Boolean, enabled: Boolean,
    onChange: (JsonObject) -> Unit, onRemove: () -> Unit,
) {
    val title = mapping.word("external_container_name").orEmpty()
    val project = mapping.word("project_id").orEmpty()
    val agent = mapping.word("assignee_agent_id")
    val team = mapping.word("assignee_team_id")
    val assignee = if (team == null) agent.orEmpty() else "team:$team"
    val overrides = mapping.objects("status_map_override")
    val states = trackerStateChoices(listOfNotNull(container), overrides)
    var expanded by remember { mutableStateOf(false) }
    val update: (String, String) -> Unit = { field, next -> onChange(buildJsonObject {
        mapping.filterKeys { it != field }.forEach { (key, value) -> put(key, value) }
        if (next.isNotEmpty()) put(field, next)
    }) }
    SettingRow(title, mapping.word("external_container_kind").orEmpty())
    if (mayChange) PlainButton("Remove $title", enabled = enabled, onClick = onRemove)
    Field("Project") {
        Select("Project for $title", listOf(Option("", "No project")) + here.all.projects.value.orEmpty().map { Option(it.id, it.name) },
            project, { update("project_id", it) }, enabled = enabled)
    }
    Field("Assignee") {
        Select("Assignee for $title", listOf(Option("", "Unassigned")) +
            here.all.agents.value.orEmpty().map { Option(it.id, it.name) } +
            here.all.teams.value.orEmpty().map { Option("team:${it.id}", it.name) },
            assignee, { next ->
                onChange(buildJsonObject {
                    mapping.filterKeys { it !in setOf("assignee_agent_id", "assignee_team_id") }.forEach { (key, value) -> put(key, value) }
                    if (next.startsWith("team:")) put("assignee_team_id", next.removePrefix("team:"))
                    else if (next.isNotEmpty()) put("assignee_agent_id", next)
                })
            }, enabled = enabled)
    }
    Field("Default priority") {
        Select("Default priority for $title", listOf("urgent", "high", "medium", "low").map { Option(it, capitalize(it)) },
            mapping.word("default_priority") ?: "medium", { update("default_priority", it) }, enabled = enabled)
    }
    if (overrides.isNotEmpty() || mayChange && states.isNotEmpty()) {
        val suffix = if (overrides.isEmpty()) "follows integration map" else "${overrides.size} set"
        PlainButton("Status overrides ($suffix)", icon = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight) { expanded = !expanded }
        if (expanded) {
            TrackerStatusMap(overrides, states, "Follow integration map", mayChange, enabled) {
                onChange(JsonObject((mapping - "status_map_override") + if (it.isEmpty()) emptyMap() else mapOf("status_map_override" to JsonArray(it))))
            }
            if (mayChange && overrides.isNotEmpty()) PlainButton("Clear overrides for $title", enabled = enabled) {
                onChange(JsonObject(mapping - "status_map_override"))
            }
        }
    }
}

@Composable
private fun TrackerStatusMap(
    saved: List<JsonObject>, states: List<TrackerStateChoice>, emptyLabel: String,
    canEdit: Boolean, enabled: Boolean, onChange: (List<JsonObject>) -> Unit,
) {
    trackerStatuses.forEach { (status, label) ->
        val current = saved.firstOrNull { it.word("task_status") == status }
        if (states.isNotEmpty() && canEdit) {
            Field(label) {
                Select("$label external state", listOf(Option("", emptyLabel)) + states.map { Option(it.id, it.label) },
                    current?.word("external_state_id").orEmpty(), { id -> onChange(trackerMappedState(saved, status, states.firstOrNull { it.id == id })) },
                    enabled = enabled)
            }
        } else SettingRow(label, current?.word("external_state_name") ?: emptyLabel)
    }
}
