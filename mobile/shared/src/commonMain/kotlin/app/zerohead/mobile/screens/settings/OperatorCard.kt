package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.put

@Composable
internal fun OperatorCard(here: Here) {
    val view = rememberLive(here.computer, "operator-config", IntegrationSettingsChanges::operator) { here.computer.integrations.operator() }
    val work = rememberWork()
    var notice by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    SettingsCard("Operator", Lucide.Compass, head = {
        val config = view.value?.objectAt("config")
        Note(if (config == null) "Checking…" else if (config.flag("enabled")) "Enabled" else "Off")
    }) {
        Note("Inspect your active company and draft reviewable multi-step plans from the command bar. The operator runs in an isolated read-only inspector with no shell, file, or write tools. Changes only happen when you apply a proposal.")
        Loaded(view, "Loading operator settings…") { current ->
            val config = current.objectAt("config") ?: return@Loaded
            val savedLimit = config.number("max_turns_per_hour") ?: 30
            Note("Used ${current.number("turns_last_hour") ?: 0} of $savedLimit turns in the last hour.")
            val adapters = current.objects("adapters")
            val eligible = adapters.filter { it.flag("eligible") }.mapNotNull { it.word("adapter") }
            val excluded = adapters.filterNot { it.flag("eligible") }
            if (!here.levels.hasRemoteSettings) {
                Note(ON_THE_COMPUTER)
                SettingRow("Status", if (config.flag("enabled")) "Enabled" else "Off")
                SettingRow("Adapter", config.word("adapter")?.let(::adapterLabel) ?: "Not set")
                SettingRow("Model", config.word("model") ?: "Not set")
                SettingRow("Effort", config.word("effort")?.let(::capitalize) ?: "Default")
                SettingRow("Hourly limit", "$savedLimit turns/hour")
            } else {
                var enabled by remember(config) { mutableStateOf(config.flag("enabled")) }
                var adapter by remember(config) { mutableStateOf(config.word("adapter").orEmpty()) }
                var model by remember(config) { mutableStateOf(config.word("model").orEmpty()) }
                var effort by remember(config) { mutableStateOf(config.word("effort").orEmpty()) }
                var turns by remember(config) { mutableStateOf(savedLimit.toString()) }
                HoldRestart { model != config.word("model").orEmpty() || turns != savedLimit.toString() }
                val tools = here.all.tools.value
                val pi = tools?.firstOrNull { it.harness == "pi" }
                val router = rememberLive(here.computer, "settings-openrouter", InstallChanges::openRouter) { here.computer.install.openRouter() }
                val catalog = rememberLive(here.computer, "operator-models", InstallChanges::openRouter) { here.computer.agentTools.openRouterModels() }
                val modelOptions = catalog.value.orEmpty().mapNotNull {
                    val id = it.id.trim().let { raw -> if (raw.startsWith("openrouter/")) raw else "openrouter/$raw" }
                    if (validOperatorModel(id)) Option(id, it.label) else null
                }.distinctBy { it.value }
                val matching = modelOptions.firstOrNull { it.value == model }?.value ?: if (model.isBlank()) "" else "custom"
                val clearMessages: () -> Unit = { notice = null; problem = null }
                Check("Enable operator", enabled, {
                    enabled = it
                    if (it && adapter.isBlank()) adapter = eligible.firstOrNull().orEmpty()
                    clearMessages()
                }, enabled = !work.busy)
                Field("Eligible adapter", hint = "Requires connected Pi 1.7.0, an OpenRouter key and openrouter/vendor/model.") {
                    val choices = (eligible + listOf(adapter).filter { it.isNotBlank() }).distinct().map { Option(it, adapterLabel(it)) }
                    Select("Eligible adapter", listOf(Option("", "Not configured")) + choices, adapter,
                        { adapter = it; clearMessages() }, enabled = !work.busy && eligible.isNotEmpty())
                }
                Field("Model") {
                    Select("Suggested OpenRouter models", listOf(Option("", "Choose a model or enter one below")) + modelOptions + Option("custom", "Custom model"),
                        matching, { if (it != "custom") model = it; clearMessages() }, enabled = !work.busy && eligible.isNotEmpty())
                    Input(model, { model = it; clearMessages() }, "Model", placeholder = "openrouter/vendor/model", enabled = !work.busy && eligible.isNotEmpty())
                }
                Field("Effort") {
                    Select("Effort", listOf(Option("", "Default")) + listOf("off", "minimal", "low", "medium", "high", "xhigh", "max").map { Option(it, capitalize(it)) },
                        effort, { effort = it; clearMessages() }, enabled = !work.busy && eligible.isNotEmpty())
                }
                Field("Max turns per hour", hint = "1–240 rolling turns/hour.") {
                    Input(turns, { turns = it; clearMessages() }, "Max turns per hour", enabled = !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (tools != null && (pi?.state != "connected" || pi.version?.trim() != "1.7.0")) {
                    Note(if (pi?.state != "connected") "Pi 1.7.0 is not connected yet."
                        else "Connected Pi is ${pi.version ?: "an unsupported version"}. Operator requires 1.7.0.")
                    TextLink("Open Agent tools") { here.go(AgentToolsRoute) }
                }
                if (router.value?.key?.set == false) {
                    Note("An install OpenRouter key is required for operator turns.")
                    TextLink("Set OpenRouter key") { here.go(SettingsRoute("tools", "openrouter")) }
                }
                val save: (Boolean) -> Unit = { clear ->
                    clearMessages()
                    val limit = runLimitValue(turns, 1, 240)
                    val trimmed = model.trim()
                    val discard = clear || !enabled && (adapter.isBlank() || trimmed.isBlank())
                    val selected = adapter.ifEmpty { eligible.firstOrNull().orEmpty() }
                    problem = when {
                        !clear && limit == null -> "Hourly turn limit must be a whole number between 1 and 240."
                        !discard && selected !in eligible -> "No eligible adapter is available on the computer."
                        !discard && !validOperatorModel(trimmed) -> "Enter an OpenRouter model formatted as openrouter/vendor/model."
                        else -> null
                    }
                    if (problem == null) work.run {
                        val saved = here.computer.integrations.saveOperator {
                            put("enabled", enabled && !clear)
                            put("adapter", selected.takeUnless { discard })
                            put("model", trimmed.takeUnless { discard })
                            put("effort", effort.ifBlank { null }.takeUnless { discard })
                            put("max_turns_per_hour", limit ?: savedLimit)
                        }
                        view.value = saved
                        notice = if (clear) "Operator turned off and configuration cleared."
                            else if (saved.objectAt("config")?.flag("enabled") == true) "Operator settings saved." else "Operator turned off."
                    }
                }
                val saved = config.flag("enabled") || config.word("adapter") != null
                Actions {
                    Button(if (work.busy) "Saving…" else "Save operator settings", enabled = !work.busy) { save(false) }
                    if (saved) Button("Turn off and clear configuration", enabled = !work.busy) { save(true) }
                }
                if (saved) Note("Turning off and clearing removes the saved adapter, model, and effort so you can disable the operator even if Pi or your OpenRouter key is unavailable.")
            }
            notice?.let { Note(it) }
            Trouble(problem)
            Trouble(work.error)
            if (excluded.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                PlainButton("Why other adapters are excluded (${excluded.size})", icon = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight) { expanded = !expanded }
                if (expanded) excluded.forEach { SettingRow(adapterLabel(it.word("adapter").orEmpty()), it.word("reason").orEmpty()) }
            }
        }
    }
}
