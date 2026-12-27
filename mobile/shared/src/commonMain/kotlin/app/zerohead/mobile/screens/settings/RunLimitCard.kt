package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.SettingsChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.runLimitValue
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

private data class RunLimit(val value: Int, val default: Int, val min: Int, val max: Int, val source: String)

@Composable
internal fun RunLimitCard(here: Here, hourly: Boolean) {
    val settings = rememberLive(here.computer, here.key("instance-settings"), InstallChanges::settings) { here.computer.settings.limits() }
    val label = if (hourly) "Maximum runs each agent starts in an hour" else "Maximum concurrent runs"
    val title = if (hourly) "Runs per agent per hour" else "Runs at once"
    val note = if (hourly) "At the limit an agent's work waits. Each run spends your subscription or budget."
        else "Lowering this does not stop running agents."
    val work = rememberWork()
    SettingsCard(title, if (hourly) Lucide.Timer else Lucide.Layers) {
        Loaded(settings, "Loading this setting.") { current ->
            val limit = if (hourly) RunLimit(current.runsPerHour, current.defaultRunsPerHour, current.minRunsPerHour, current.maxRunsPerHour, current.runsPerHourSource)
                else RunLimit(current.maxRuns, current.defaultMaxRuns, current.minMaxRuns, current.maxMaxRuns, current.maxRunsSource)
            var draft by rememberSaveable(limit.value, limit.source) { mutableStateOf(limit.value.toString()) }
            var problem by remember(limit) { mutableStateOf<String?>(null) }
            val override = when (limit.source) {
                "flag" -> if (hourly) "--runs-per-hour flag" else "--max-runs flag"
                "env" -> if (hourly) "ZEROHEAD_RUNS_PER_HOUR environment variable" else "ZEROHEAD_MAX_RUNS environment variable"
                else -> null
            }
            val readOnly = !here.levels.hasRemoteSettings || override != null
            if (readOnly) {
                val unit = if (limit.value == 1) "run" else "runs"
                val interval = if (hourly) "per agent per hour" else "at once"
                val source = when (limit.source) {
                    "default" -> " (default)"
                    "setting" -> " (saved)"
                    else -> ""
                }
                Text("${limit.value} $unit $interval$source")
            } else {
                val save: () -> Unit = {
                    val value = runLimitValue(draft, limit.min, limit.max)
                    if (value == null) {
                        problem = "Enter a whole number from ${limit.min} to ${limit.max}."
                    } else if (value != limit.value) {
                        work.run {
                            settings.value = here.computer.settings.saveLimit(if (hourly) "runs_per_hour" else "max_runs", value)
                            settings.refresh()
                        }
                    }
                }
                Field(label, error = problem) {
                    Input(draft, { draft = it; problem = null }, label, enabled = !work.busy,
                        options = KeyboardOptions(keyboardType = KeyboardType.Number), onGo = save)
                }
                Button(if (work.busy) "Saving…" else "Save", kind = ButtonKind.PRIMARY, enabled = !work.busy && draft.trim() != limit.value.toString(), onClick = save)
            }
            val range = if (readOnly) "allowed range: " else ""
            Note("Default is ${limit.default} ($range${limit.min}–${limit.max}). $note")
            override?.let { Note("Overridden by the $it for this server process. The saved setting cannot be changed while this override is active.") }
            if (!here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
            Trouble(work.error)
            if (hourly) RunUsageBars(here, limit.value)
        }
    }
}

@Composable
private fun RunUsageBars(here: Here, limit: Int) {
    val usage = rememberLive(here.computer, here.key("run-usage/$limit"), SettingsChanges::usage, every = 30.seconds) {
        here.computer.settings.usage()
    }
    var all by rememberSaveable { mutableStateOf(false) }
    Label("Used in the last hour")
    Loaded(usage, "Loading what is used.") { agents ->
        if (agents.isEmpty()) Note("No agent has started a run in the last hour.")
        val withCompany = agents.map { it.companyId }.distinct().size > 1
        (if (all) agents else agents.take(5)).forEach { agent ->
            val name = if (withCompany) "${agent.agentName} (${agent.companyName})" else agent.agentName
            val used = "${agent.runs} of $limit used"
            Beside { Text(name); Note(used) }
            val percent = if (limit <= 0) 100 else (agent.runs * 100.0 / limit).roundToInt().coerceIn(0, 100)
            BudgetBar(percent, "$name: $used in the last hour")
            if (agent.runs >= limit) {
                val next = agent.nextStartAt
                Note(if (next == null) "At the limit. It starts no runs."
                    else "At the limit. Its next run can start at ${clockTime(next, here.all.now)}.")
            }
        }
        if (agents.size > 5) Button(if (all) "Show fewer" else "Show all ${agents.size} agents") { all = !all }
    }
}
