package app.zerohead.mobile.screens.connectors

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.settings.NeedsAccount
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.OccasionSteps
import app.zerohead.mobile.shared.StepsField
import app.zerohead.mobile.shared.stepsHint
import app.zerohead.mobile.shared.stepsText
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.*

@Composable
internal fun ConnectorTriggers(here: Here, connector: Connector) {
    val api = here.api.connectors
    val writable = here.levels.hasRemoteSettings
    val triggers = here.all.triggers
    var adding by remember { mutableStateOf(false) }
    var toggleDelivery by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Trigger?>(null) }
    var events by remember { mutableStateOf<Trigger?>(null) }
    var removing by remember { mutableStateOf<Trigger?>(null) }
    val work = rememberWork()
    val delivery = rememberLive(here.computer, here.key("composio/trigger-delivery"), { it.name == "composio.changed" || DeviceSettingsChanges.connected(it) }) {
        api.triggerDelivery()
    }
    Label("Triggers")
    Loaded(delivery, "Checking trigger delivery…") { state ->
        if (!state.linked) {
            NeedsAccount("To receive events from Composio, add this computer to a free zerohead account.")
        } else if (state.on) {
            if (writable && connector.composio?.accountStatus == "active") OutlineButton("Add a trigger") { adding = true }
        } else {
            Note("Triggers start a task or record events when something happens in ${connector.name}. They are turned off.")
        }
        if (writable && state.linked) PlainButton(if (state.on) "Turn off trigger delivery" else "Turn on trigger delivery") {
            toggleDelivery = true
        }
    }
    if (toggleDelivery) delivery.value?.let { state ->
        val action = if (state.on) "Turn off trigger delivery" else "Turn on trigger delivery"
        ConfirmSheet("$action?", "This applies to every Composio app on this computer.", action, { toggleDelivery = false }, calm = state.on) {
            api.setTriggerDelivery(!state.on)
            delivery.refresh()
            toggleDelivery = false
        }
    }
    Loaded(triggers, "Loading triggers…") { all ->
        val list = all.filter { it.connectorId == connector.id }
        if (list.isEmpty()) Note("No triggers yet.")
        list.forEach { trigger ->
            var released by remember(trigger.id, trigger.held?.since) { mutableStateOf(false) }
            Card {
                Text(trigger.name)
                Note(triggerLine(trigger, trigger.agentId?.let(here.all::nameOf), here.all.now))
                if (here.levels.hasSteps && trigger.rule == "create_task") {
                    if (trigger.steps.isNotEmpty()) Note(stepsText(here, trigger.steps))
                    trigger.lastOccasion?.let { last -> OccasionSteps(here, last) { triggers.refresh() } }
                }
                triggerHold(trigger)?.let { hold ->
                    Note(hold, color = if (trigger.resume == "owner") Zh.colors.text else Zh.colors.textMuted)
                    if (writable && !released) OutlineButton("Let it create tasks again", enabled = !work.busy) {
                        work.run {
                            api.triggerUpdate(trigger.id) { put("release", true) }
                            released = true
                            triggers.refresh()
                        }
                    }
                }
                trigger.openTaskId?.let { TextLink("Open task") { here.go(TaskRoute(it)) } }
                Actions {
                    if (writable) {
                        OutlineButton(if (trigger.paused) "Resume" else "Pause", enabled = !work.busy) {
                            work.run { api.triggerUpdate(trigger.id) { put("paused", !trigger.paused) }; triggers.refresh() }
                        }
                        PlainButton("Edit", enabled = !work.busy) { edit = trigger }
                        PlainButton("Remove", enabled = !work.busy) { removing = trigger }
                    }
                    PlainButton("Events") { events = trigger }
                }
            }
        }
    }
    Trouble(work.error)
    if (adding || edit != null) TriggerEditor(here, connector, edit, { adding = false; edit = null }) {
        adding = false
        edit = null
        triggers.refresh()
    }
    removing?.let { trigger ->
        ConfirmSheet("Remove ${trigger.name}?", "New events will stop. Its existing tasks stay.", "Remove trigger", { removing = null }, calm = true) {
            api.triggerDelete(trigger.id)
            triggers.refresh()
            removing = null
        }
    }
    events?.let { trigger ->
        val log = rememberLive(here.computer, here.key("triggers/events/${trigger.id}"), ConnectorChanges::triggers) { api.triggerEvents(trigger.id) }
        Sheet("Events of ${trigger.name}", { events = null }, out = { PlainButton("Close") { events = null } }, main = {}) {
            Loaded(log, "Loading events…") { list ->
                if (list.isEmpty()) Note("No events yet.")
                list.forEach { event ->
                    Card {
                        Text(event.summary)
                        Note("${eventOutcome(event) { here.all.task(it)?.number }} · ${agoWords(event.receivedAt, here.all.now)}")
                        event.taskId?.let { TextLink("Open task") { events = null; here.go(TaskRoute(it)) } }
                        event.payload?.let { data ->
                            var expanded by remember(event.id) { mutableStateOf(false) }
                            PlainButton(if (expanded) "Hide event details" else "Show event details") { expanded = !expanded }
                            if (expanded) Exact(readable.encodeToString(JsonElement.serializer(), data))
                        }
                    }
                }
            }
        }
    }
}

private val readable = Json { prettyPrint = true }

@Composable
private fun TriggerEditor(here: Here, connector: Connector, trigger: Trigger?, close: () -> Unit, saved: () -> Unit) {
    val api = here.api.connectors
    val types = if (trigger == null) rememberLive(here.computer, here.key("triggers/types/${connector.id}"), ConnectorChanges::list) {
        api.triggerTypes(connector.id)
    } else null
    val bots = here.all.agentList
    var selected by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var values by remember { mutableStateOf(emptyMap<String, String>()) }
    var rule by remember { mutableStateOf(trigger?.rule ?: if (bots.isEmpty()) "record" else "create_task") }
    var agent by remember { mutableStateOf(trigger?.agentId ?: bots.singleOrNull()?.id.orEmpty()) }
    var template by remember { mutableStateOf(trigger?.template.orEmpty()) }
    var hour by remember { mutableStateOf(trigger?.perHour?.toString() ?: "6") }
    var day by remember { mutableStateOf(trigger?.perDay?.toString() ?: "30") }
    var resume by remember { mutableStateOf(trigger?.resume ?: "owner") }
    var steps by remember { mutableStateOf(trigger?.steps.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val list = types?.value.orEmpty()
    val current = list.firstOrNull { it.slug == selected } ?: list.singleOrNull()
    val fields = remember(current) { current?.config?.let(::triggerFields).orEmpty() }
    val work = rememberWork()
    val creates = rule == "create_task"
    val hourCap = triggerCap(hour)
    val dayCap = triggerCap(day)
    Sheet(
        if (trigger == null) "Add a trigger" else "Edit ${trigger.name}",
        close, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton(if (trigger == null) "Add trigger" else "Save trigger",
                enabled = !work.busy && (trigger != null || current != null) && (!creates || agent.isNotBlank() && hourCap != null && dayCap != null)) {
                problem = if (creates) stepsProblem(steps, agent, bots) else null
                if (problem == null) work.run {
                    val fieldsToSend: JsonObjectBuilder.() -> Unit = {
                        put("rule", rule)
                        if (creates) {
                            put("agent_id", agent)
                            put("template", template.trim().takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
                            put("per_hour", requireNotNull(hourCap))
                            put("per_day", requireNotNull(dayCap))
                            put("resume", resume)
                            if (here.levels.hasSteps && stepsWire(steps) != stepsWire(trigger?.steps.orEmpty())) put("steps", stepsWire(steps))
                        } else if (trigger != null) {
                            put("agent_id", JsonNull)
                            put("template", JsonNull)
                        }
                    }
                    if (trigger == null) api.triggerCreate(connector.id) {
                        put("slug", requireNotNull(current).slug)
                        put("config", buildTriggerFields(fields, values))
                        fieldsToSend()
                    } else api.triggerUpdate(trigger.id, fieldsToSend)
                    saved()
                }
            }
        },
    ) {
        if (types != null) Loaded(types, "Loading trigger types…") {
            if (list.isEmpty()) Note("This app offers no triggers.")
            if (list.size > 1) {
                Input(query, { query = it }, "Filter triggers", placeholder = "Filter triggers")
                val visible = list.filter { it == current || it.name.contains(query, true) || it.description.contains(query, true) }
                Select("Trigger", listOf(Option("", "Choose a trigger")) + visible.map { Option(it.slug, it.name) }, current?.slug.orEmpty(), {
                    selected = it
                    values = emptyMap()
                }, enabled = !work.busy)
            }
            current?.let { Note(it.description) }
            fields.forEach { field ->
                val value = values[field.name] ?: field.initial
                val label = if (field.required) field.label else "${field.label} (optional)"
                Field(label, hint = listOf(field.hint, if (field.kind == "list") "Separate items with commas." else "").filter(String::isNotEmpty).joinToString(" ").ifEmpty { null }) {
                    if (field.kind == "boolean") Select(label, listOf(Option("", "Choose"), Option("true", "Yes"), Option("false", "No")), value,
                        { values = values + (field.name to it) }, enabled = !work.busy)
                    else Input(value, { values = values + (field.name to it) }, label, enabled = !work.busy)
                }
            }
        }
        val rules = listOf(Option("record", "Record it")) + if (bots.isNotEmpty() || creates) listOf(Option("create_task", "Create a task")) else emptyList()
        Field("When an event comes") { Select("When an event comes", rules, rule, { rule = it }, enabled = !work.busy) }
        if (creates) {
            Field("Agent") {
                Select("Agent", listOf(Option("", "Choose an agent")) + bots.map { Option(it.id, it.name) }, agent, { agent = it }, enabled = !work.busy)
            }
            if (here.levels.hasSteps) Field("What follows", hint = if (trigger?.lastOccasion?.state == "open" && trigger.steps.isNotEmpty())
                "Changing them stops the steps that have not started yet." else stepsHint(steps)) {
                StepsField(here, steps, { steps = it }, !work.busy)
            }
            Field("Task title (optional)", hint = "Use {field} for a field of the event, such as “New email from {sender}”.") { Input(template, { template = it }, "Task title (optional)", enabled = !work.busy) }
            Field("Tasks an hour, at most", hint = "0 to 60") { Input(hour, { hour = it }, "Tasks an hour, at most", enabled = !work.busy) }
            Field("Tasks a day, at most", hint = "0 to 60") { Input(day, { day = it }, "Tasks a day, at most", enabled = !work.busy) }
            Note("One task at a time: while a task is open, later events are added to it without starting another run.")
            Field("At a cap") {
                Select("At a cap", listOf(Option("owner", "Wait for me"), Option("auto", "Resume automatically")), resume, { resume = it }, enabled = !work.busy)
            }
        }
    }
}
