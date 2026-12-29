package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.TwoParts
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
fun CostsScreen(here: Here) {
    var period by rememberSaveable(here.company.id) { mutableStateOf("this_month") }
    val now = here.all.now
    val (from, to) = spendingRange(period, now)
    val byAgent = if (period == "this_month") here.all.costs else
        rememberLive(here.computer, here.key("costs/agent/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to) }
    val byDay = rememberLive(here.computer, here.key("costs/day/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to, "day") }
    val desk = Zh.desk
    Screen(spendingBack(here), wide = if (desk) Wide.LIST else Wide.WORDS) {
        item {
            SpendingTabs(here, "costs")
            SpendingHeading("Costs", "What agents spent, by agent and by day. Days and months are UTC.")
            Inset(listOf(Option("this_month", "This month"), Option("last_month", "Last month"), Option("last_7_days", "Last 7 days")), period, { period = it }, if (desk) Modifier.widthIn(max = 420.dp) else Modifier, raised = true)
            Note("${utcWords(from)} to ${utcWords(to)} (end not included)", Modifier.padding(top = 4.dp, bottom = 12.dp))
        }
        live(byAgent, "Loading costs…") { agents ->
            live(byDay, "Loading costs…") { days ->
                if (agents.isEmpty()) item {
                    Empty("No usage in this period", "Costs appear here once agents run. Try another period if you expected to see something.", Lucide.Coins)
                } else {
                    val total = totalCosts(agents)
                    item {
                        if (desk) Card {
                            Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                                Total("Priced total", if (total.pricedE7 == 0L && (total.hasUnpriced || total.hasEstimated)) "no priced usage" else money(total.pricedE7))
                                if (total.hasEstimated) Total("Estimated total", money(total.estimatedE7))
                            }
                            if (total.pricedE7 > 0) Note(ROUNDED_UP)
                            About(total, agents)
                        } else Card {
                            Note("Priced total")
                            Text(if (total.pricedE7 == 0L && (total.hasUnpriced || total.hasEstimated)) "no priced usage" else money(total.pricedE7),
                                style = Zh.type.field)
                            if (total.pricedE7 > 0) Note(ROUNDED_UP)
                            if (total.hasEstimated) {
                                Note("Estimated total")
                                Text(money(total.estimatedE7), style = Zh.type.field)
                            }
                            About(total, agents)
                        }
                    }
                    val agentTable: @Composable () -> Unit = {
                        CostTable("By agent", "Agent", agents) { row ->
                            val id = row.agentId
                            if (id != null) here.all.nameOf(id).takeUnless { it == "An agent" } ?: "Agent ${id.take(8)}"
                            else if (row.source == "operator") "Operator" else "No agent"
                        }
                    }
                    val dayTable: @Composable () -> Unit = {
                        CostTable("By day (UTC)", "Day", days.sortedByDescending { it.day }) { row ->
                            (row.day ?: "Unknown day") + if (row.source == "operator") " · Operator" else ""
                        }
                    }
                    if (desk) item { TwoParts(least = 420.dp, gap = 28.dp, one = { agentTable() }) { dayTable() } } else {
                        item { agentTable() }
                        item { dayTable() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Total(label: String, sum: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Note(label)
    Text(sum, style = Zh.type.field.copy(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight(650)))
}

/** What the totals leave out. */
@Composable
private fun About(total: CostTotals, agents: List<CostRow>) {
    if (total.hasEstimated) Alert("Estimates come from runs that ended without reporting usage. They are counted against budgets and kept separate from priced spend.", tone = AlertTone.WARNING)
    if (total.hasUnpriced) Alert("Some usage has no price reported (${countTokens(agents.sumOf { it.unpricedInputTokens })} input / " +
        "${countTokens(agents.sumOf { it.unpricedOutputTokens })} output tokens). It appears as tokens in its own column and is not part of the dollar total.",
        tone = AlertTone.WARNING)
}

@Composable
private fun CostTable(title: String, first: String, rows: List<CostRow>, name: (CostRow) -> String) {
    Label(title)
    val wideWords = LocalDensity.current.fontScale >= 1.45f
    Card(pad = 0.dp) {
        Column {
            if (!wideWords) CostCells(first, "Priced", "Estimated", "No price reported")
            for ((index, row) in rows.withIndex()) {
                if (index > 0 || !wideWords) Hairline()
                val tokens = if (row.unpricedInputTokens + row.unpricedOutputTokens == 0L) "—"
                else "${countTokens(row.unpricedInputTokens)} in / ${countTokens(row.unpricedOutputTokens)} out"
                val estimate = if (row.estimatedCostE7 == 0L) "—" else money(row.estimatedCostE7)
                if (wideWords) Column(Modifier.padding(12.dp)) {
                    Text(name(row))
                    Facts(listOf(Fact("Priced", pricedCell(row)), Fact("Estimated", estimate), Fact("No price reported", tokens)))
                } else CostCells(name(row), pricedCell(row), estimate, tokens)
            }
        }
    }
}

@Composable
private fun CostCells(first: String, priced: String, estimated: String, unpriced: String) {
    Row(Modifier.padding(vertical = 9.dp)) {
        Text(first, Modifier.weight(.28f).padding(horizontal = 6.dp), Zh.type.small)
        Text(priced, Modifier.weight(.20f).padding(horizontal = 3.dp), Zh.type.small, align = TextAlign.End)
        Text(estimated, Modifier.weight(.24f).padding(horizontal = 3.dp), Zh.type.small, align = TextAlign.End)
        Text(unpriced, Modifier.weight(.28f).padding(horizontal = 6.dp), Zh.type.small, align = TextAlign.End)
    }
}
