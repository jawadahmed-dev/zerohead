package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.SettingsChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun RunsPerHourCard(here: Here) = RunLimitCard(
    here,
    title = "Runs per agent per hour",
    icon = Lucide.Timer,
    label = "Maximum runs each agent starts in an hour",
    note = "At the limit an agent's work waits. Each run spends your subscription or budget.",
    interval = "per agent per hour",
    field = "runs_per_hour",
    flag = "--runs-per-hour",
    variable = "ZEROHEAD_RUNS_PER_HOUR",
    read = { RunLimit(it.runsPerHour, it.defaultRunsPerHour, it.minRunsPerHour, it.maxRunsPerHour, it.runsPerHourSource) },
    usage = { RunUsageBars(here, it) },
)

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
