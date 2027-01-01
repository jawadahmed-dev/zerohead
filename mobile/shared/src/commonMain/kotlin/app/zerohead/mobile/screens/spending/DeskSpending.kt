package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Tiles
import app.zerohead.mobile.desktop.TwoParts
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.IncidentPage
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section

/**
 * Spending in a window: the month as one large number, each bot's part of it, and beside them, where
 * there is room, what may be spent and how full the subscriptions are.
 */
@Composable
internal fun DeskSpending(here: Here) {
    val all = here.all
    val now = all.now
    val budgets = all.budgets
    val agents = all.agentList
    val teams = all.teams.value.orEmpty()
    val windows = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val incidents = rememberLive(here.computer, here.key("budget/incidents"), SpendingChanges::incidents) { here.api.spending.incidents() }
    val paging = rememberWork()
    var older by remember(here.api) { mutableStateOf<List<IncidentPage>>(emptyList()) }
    var editing by remember(here.api) { mutableStateOf<BudgetSubject?>(null) }
    var stops by rememberSaveable { mutableStateOf(false) }
    val month = monthName(now)
    Screen(here.onBack, wide = Wide.LIST) {
        item("title") { SpendingTitle(here, "budgets") }
        live(budgets, "Loading budgets…") { current ->
            current.fault?.let { fault -> item("fault") { Box(Modifier.padding(top = 16.dp)) { SpendFaultCard(here, fault, budgets::refresh) } } }
            live(all.costs, "Loading budgets…") { rows ->
                item("month") {
                    Column(Modifier.padding(top = 8.dp, bottom = 10.dp)) {
                        MonthSpend(rows, current.budgets.find { it.scope == "company" }, month)
                        if (totalCosts(rows).pricedE7 > 0) Note(ROUNDED_UP, Modifier.padding(top = 4.dp))
                    }
                }
                item("parts") {
                    TwoParts(least = 380.dp, first = 1.15f, gap = 56.dp, one = {
                        if (agents.isEmpty()) Empty("No agents yet", "Hire an agent first. Each agent can have its own monthly budget.", Lucide.Wallet) {
                            TextLink("Go to agents") { here.sections.open(Section.TEAM) }
                        } else QuietHead("Who spent it", Modifier.padding(top = 20.dp, bottom = 6.dp))
                        val byAgent = bySpender(rows)
                        val most = byAgent.maxOfOrNull { (_, mine) -> totalCosts(mine).countedE7 } ?: 0
                        for ((id, mine) in byAgent) key(id) { AgentSpend(here, id, mine, most) }
                        // One that spent nothing and is held is said all the same.
                        val quiet = agents.filter { agent -> byAgent.none { it.first == agent.id } }
                        val held = quiet.filter { agent -> agentHolds(agent, now).any { it.spending } }
                        for (agent in held) key(agent.id) { AgentSpend(here, agent.id, emptyList(), most) }
                        quietWords(quiet - held.toSet(), agents, month)?.let { Note(it, Modifier.padding(top = 8.dp)) }
                        if (teams.isNotEmpty()) {
                            QuietHead("By team", Modifier.padding(top = 24.dp, bottom = 2.dp))
                            for (team in teams) key(team.id) {
                                val people = teamPeople(team.id, agents, teams).map { it.id }.toSet()
                                TeamSpend(teamPath(team, teams), people.size, rows.filter { it.agentId in people }, most)
                            }
                        }
                    }) {
                        QuietHead("Budgets", Modifier.padding(top = 20.dp, bottom = 2.dp))
                        BudgetLines(here, current, rows) { editing = it }
                        windows.value?.takeIf { it.isNotEmpty() }?.let { list ->
                            QuietHead("Subscriptions", Modifier.padding(top = 24.dp, bottom = 2.dp))
                            for (window in list.sortedWith(compareBy({ it.adapter }, { it.label }))) key(window.adapter, window.label) { WindowLine(window, now) }
                        }
                    }
                }
            }
        }
        live(incidents, "Loading incidents…") { first ->
            val loaded = (listOf(first) + older).flatMap { it.incidents }.distinctBy { it.id }
            val next = (older.lastOrNull() ?: first).nextBefore
            item("stops") {
                if (loaded.isEmpty()) Note("No budget has warned or stopped anybody yet.", Modifier.padding(top = 20.dp))
                else FoldLine("Warnings and stops, ${loaded.size}${if (next != null) "+" else ""}", stops, Modifier.padding(top = 18.dp)) { stops = !stops }
            }
            if (stops) {
                item("stopped") { Tiles(loaded.size, gap = 24.dp) { at -> Column(Modifier.fillMaxWidth()) { IncidentRow(here, loaded[at], teams) } } }
                if (next != null) item("older") {
                    OutlineButton(if (paging.busy) "Loading…" else "Load older", Modifier.padding(top = 14.dp), enabled = !paging.busy) {
                        paging.run { older = older + here.api.spending.incidents(next) }
                    }
                    Trouble(paging.error)
                }
            }
        }
    }
    editing?.let { subject ->
        val budget = budgets.value?.budgets?.find { it.scope == subject.scope && (it.agentId ?: it.teamId) == subject.id }
        BudgetSheet(here, subject.scope, subject.id, subject.name, subject.words, budget, { editing = null }) {
            budgets.refresh()
            all.agents.refresh()
            incidents.refresh()
        }
    }
}

/** What a team and the teams under it spent. Its budget, when it has one, is among the others. */
@Composable
private fun TeamSpend(name: String, people: Int, rows: List<CostRow>, most: Long) = Column(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
    val total = totalCosts(rows)
    Amount(name, "$people ${if (people == 1) "agent" else "agents"}", if (total.countedE7 == 0L && !total.hasUnpriced) "Nothing" else spentWords(total))
    SpentPart(total.countedE7, most)
}

/** Costs in a window: another month or the last days, by bot and beside it by day. */
@Composable
internal fun DeskCosts(here: Here) {
    var period by rememberSaveable(here.company.id) { mutableStateOf("this_month") }
    val (from, to) = spendingRange(period, here.all.now)
    val byAgent = if (period == "this_month") here.all.costs else
        rememberLive(here.computer, here.key("costs/agent/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to) }
    val byDay = rememberLive(here.computer, here.key("costs/day/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to, "day") }
    Screen(spendingBack(here), wide = Wide.LIST) {
        item("title") {
            SpendingTitle(here, "costs")
            Filters(listOf(Filter("this_month", "This month"), Filter("last_month", "Last month"), Filter("last_7_days", "Last 7 days")), period, { period = it }, Modifier.wider(9.dp), over = 10.dp)
        }
        live(byAgent, "Loading costs…") { agents ->
            live(byDay, "Loading costs…") { days ->
                if (agents.isEmpty()) item("none") {
                    Empty("No usage in this period", "Costs appear here once agents run. Try another period if you expected to see something.", Lucide.Coins)
                } else {
                    item("total") {
                        val total = totalCosts(agents)
                        Column(Modifier.padding(bottom = 10.dp)) {
                            Figure(spentWords(total), "${utcDay(from)} to ${utcDay(to - 1)}")
                            Note(listOfNotNull(aboutSpend(agents)?.let { "$it." }, "Days begin at 00:00 UTC.", ROUNDED_UP.takeIf { total.pricedE7 > 0 }).joinToString(" "), Modifier.padding(top = 8.dp))
                        }
                    }
                    item("parts") {
                        TwoParts(least = 380.dp, gap = 56.dp, one = {
                            QuietHead("By agent", Modifier.padding(top = 20.dp, bottom = 6.dp))
                            val mine = bySpender(agents)
                            val most = mine.maxOf { (_, rows) -> totalCosts(rows).countedE7 }
                            for ((id, rows) in mine) key(id) { AgentSpend(here, id, rows, most) }
                        }) {
                            QuietHead("By day", Modifier.padding(top = 20.dp, bottom = 2.dp))
                            val each = days.groupBy { it.day.orEmpty() }.toList().sortedByDescending { it.first }
                            val top = each.maxOfOrNull { (_, rows) -> totalCosts(rows).countedE7 } ?: 0
                            for ((day, rows) in each) key(day) { DaySpend(day, rows, top) }
                        }
                    }
                }
            }
        }
    }
}
