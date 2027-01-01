package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Tiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.UsageWindow
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.RunsRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt

@Composable
fun UsageScreen(here: Here) {
    val windows = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val cooldowns = rememberLive(here.computer, "usage/cooldowns", SpendingChanges::cooldowns) { here.computer.usage.cooldowns() }
    val now = here.all.now
    val desk = Zh.desk
    Screen(if (desk) spendingBack(here) else here.onBack, wide = if (desk) Wide.LIST else Wide.WORDS) {
        item {
            if (!desk) return@item Say("Subscriptions", "How much of each is used, as the last run said.", Modifier.padding(bottom = 10.dp))
            SpendingTabs(here, "usage")
            SpendingHeading("Subscription usage", "How full each agent type's subscription windows are, as last reported by a run.")
        }
        live(windows, "Loading usage…") { list ->
            val groups = list.groupBy { it.adapter }.toList().sortedBy { it.first }
            if (groups.isEmpty()) item {
                Empty("No usage windows reported yet", "Agent types that report subscription usage (for example Claude Code, with its five-hour and seven-day windows) appear here after one of their runs reports it.", Lucide.Gauge) {
                    TextLink("See recent runs") { here.go(RunsRoute) }
                }
            }
            val tool: @Composable (Pair<String, List<UsageWindow>>) -> Unit = { (adapter, observed) ->
                val exhausted = observed.any { (windowHoldEnd(it) ?: 0) > now }
                val held = here.all.agentList.filter { it.adapter == adapter && (it.usageLimitedUntil ?: 0) > now }
                Part(Modifier.padding(bottom = 12.dp)) {
                    Text("${adapterLabel(adapter)} · ${if (exhausted) "held" else "running normally"}", style = if (desk) Zh.type.body else Zh.type.slip)
                    observed.sortedBy { it.label }.forEachIndexed { idx, window ->
                        if (idx > 0) Hairline()
                        key(window.label) { WindowRow(here, window, now) { windows.refresh(); here.all.agents.refresh() } }
                    }
                    if (held.isNotEmpty()) {
                        Note("Held in this company:")
                        Actions { held.forEach { agent -> TextLink(agent.name) { here.go(AgentRoute(agent.id)) } } }
                    }
                }
            }
            if (desk) item { Tiles(groups.size, least = 420.dp) { tool(groups[it]) } } else items(groups, key = { it.first }) { tool(it) }
        }
        live(cooldowns, "Loading fallback cooldowns…") { list ->
            val active = list.filter { it.untilAt > now }
            if (active.isNotEmpty()) item {
                Part {
                    Text("Active fallback cooldowns", style = if (desk) Zh.type.body else Zh.type.slip)
                    Note("Tools on cooldown are skipped automatically while a fallback covers. Clear a cooldown to try the primary tool again right away.")
                    active.forEach { cooldown ->
                        key(cooldown.adapter, cooldown.modelKey, cooldown.reason) {
                            val work = rememberWork()
                            Hairline()
                            val model = cooldown.modelKey.takeIf(String::isNotBlank)?.let { " ($it)" }.orEmpty()
                            Text("${adapterLabel(cooldown.adapter)}$model · ${cooldownReason(cooldown.reason)}")
                            Note("On cooldown until ${resetWords(cooldown.untilAt, now)}")
                            if (here.levels.hasRemoteSettings) OutlineButton(if (work.busy) "Clearing…" else "Clear", enabled = !work.busy) {
                                work.run {
                                    here.computer.usage.clearCooldown(cooldown.adapter, cooldown.modelKey)
                                    cooldowns.refresh()
                                }
                            } else Note(ON_THE_COMPUTER)
                            Trouble(work.error)
                        }
                    }
                }
            }
        }
    }
}

/** A card in a window. On a phone it stands open on the page. */
@Composable
private fun Part(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    if (Zh.desk) Card(modifier, content = content) else Column(modifier.padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), content = content)

@Composable
private fun WindowRow(here: Here, window: UsageWindow, now: Long, changed: () -> Unit) {
    var clear by remember { mutableStateOf(false) }
    val label = windowLabel(window.label)
    val rounded = (window.usedPercent * 10).roundToInt().toDouble() / 10
    val percent = rounded.toString().removeSuffix(".0") + "% used"
    Text("$label · $percent")
    BudgetBar(window.usedPercent.roundToInt(), "$label: $percent")
    val reset = window.resetsAt?.let { "${if (it > now) "Resets" else "Reset time was"} ${resetWords(it, now)}" }
        ?: "No reset time reported"
    Note("$reset · last observed ${relativeTime(window.observedAt, now)}")
    val end = windowHoldEnd(window)
    if (end != null && end > now) {
        val why = when {
            window.resetsAt == null -> " (no reset time was reported, so they are held for one hour from when it was seen)"
            end < window.resetsAt -> " (capped at 8 days from when it was seen)"
            else -> ""
        }
        Alert("This window is full. Agents of this type are held until it resets at ${resetWords(end, now)}$why.", tone = AlertTone.WARNING)
        OutlineButton("Clear this limit") { clear = true }
    } else if (window.usedPercent >= 100) {
        Note("It was full when last seen, but its reset time has passed, so nothing is held for it now.")
    }
    if (clear) ConfirmSheet(
        "Clear the ${label.lowercase()} limit for ${adapterLabel(window.adapter)}?",
        "Use this when the reported reset time was wrong. If a later run still sees this window full, the hold returns.",
        "Confirm clear", { clear = false }, calm = true, out = "Cancel",
    ) {
        here.computer.usage.clearWindow(window.adapter, window.label)
        changed()
        clear = false
    }
}
