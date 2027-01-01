package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate

/** What was spent, for the eye. Usage whose price nobody knows is never $0. */
internal fun spentWords(total: CostTotals): String =
    if (total.countedE7 == 0L && total.hasUnpriced) "No price" else money(total.countedE7) + if (total.hasUnpriced) "+" else ""

/** What the amount leaves out, or counts without being sure. */
internal fun aboutSpend(rows: List<CostRow>): String? {
    val total = totalCosts(rows)
    return listOfNotNull(
        "${countTokens(rows.sumOf { it.unpricedInputTokens })} tokens in and ${countTokens(rows.sumOf { it.unpricedOutputTokens })} out have no price".takeIf { total.hasUnpriced },
        "${money(total.estimatedE7)} is estimated".takeIf { total.hasEstimated },
    ).joinToString(", ").ifEmpty { null }
}

@Composable
private fun PageTitle(text: String) = Text(text, Modifier.padding(top = 4.dp).semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))

/**
 * Spending on a phone: the month as one large number with what it is out of, each bot's part of it, and
 * then what may be spent and how full the subscriptions are.
 */
@Composable
internal fun PhoneSpending(here: Here) {
    val all = here.all
    val now = all.now
    val budgets = all.budgets
    val costs = all.costs
    val agents = all.agentList
    val teams = all.teams.value.orEmpty()
    val windows = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val incidents = rememberLive(here.computer, here.key("budget/incidents"), SpendingChanges::incidents) { here.api.spending.incidents() }
    val paging = rememberWork()
    var older by remember(here.api) { mutableStateOf<List<IncidentPage>>(emptyList()) }
    var editing by remember(here.api) { mutableStateOf<BudgetSubject?>(null) }
    var stops by rememberSaveable { mutableStateOf(false) }
    val month = monthName(now)
    Screen(here.onBack, top = 4.dp) {
        item("title") { PageTitle("Spending") }
        live(budgets, "Loading budgets…") { current ->
            current.fault?.let { fault -> item("fault") { Box(Modifier.padding(top = 12.dp)) { SpendFaultCard(here, fault, budgets::refresh) } } }
            live(costs, "Loading budgets…") { rows ->
                val company = current.budgets.find { it.scope == "company" }
                item("month") { MonthSpend(rows, company, month) }

                if (agents.isEmpty()) item("none") {
                    Empty("No agents yet", "Hire an agent first. Each agent can have its own monthly budget.", Lucide.Wallet) {
                        TextLink("Go to agents") { here.sections.open(Section.TEAM) }
                    }
                }
                val byAgent = bySpender(rows)
                val most = byAgent.maxOfOrNull { (_, mine) -> totalCosts(mine).countedE7 } ?: 0
                item("room") { Box(Modifier.height(14.dp)) }
                items(byAgent, key = { "spent/${it.first}" }) { (id, mine) -> AgentSpend(here, id, mine, most) }
                // One that spent nothing and is held is said all the same.
                val quiet = agents.filter { agent -> byAgent.none { it.first == agent.id } }
                val held = quiet.filter { agent -> agentHolds(agent, now).any { it.spending } }
                items(held, key = { "spent/${it.id}" }) { AgentSpend(here, it.id, emptyList(), most) }
                quietWords(quiet - held.toSet(), agents, month)?.let { words -> item("quiet") { Note(words, Modifier.padding(top = 8.dp)) } }

                item("budgets") {
                    Label("Budgets")
                    BudgetLines(here, current, rows) { editing = it }
                }
            }
        }
        windows.value?.takeIf { it.isNotEmpty() }?.let { list ->
            item("usage") {
                Label("Subscriptions")
                for (window in list.sortedWith(compareBy({ it.adapter }, { it.label }))) key(window.adapter, window.label) { WindowLine(window, now) }
            }
        }
        item("more") {
            Column(Modifier.padding(top = 18.dp)) {
                FoldLine("Subscriptions in full", null) { here.go(UsageRoute) }
                FoldLine("Day by day, and last month", null) { here.go(CostsRoute) }
            }
        }
        live(incidents, "Loading incidents…") { first ->
            val loaded = (listOf(first) + older).flatMap { it.incidents }.distinctBy { it.id }
            val next = (older.lastOrNull() ?: first).nextBefore
            item("stops") {
                if (loaded.isEmpty()) Note("No budget has warned or stopped anybody yet.", Modifier.padding(top = 12.dp))
                else FoldLine("Warnings and stops, ${loaded.size}${if (next != null) "+" else ""}", stops) { stops = !stops }
            }
            if (stops) {
                items(loaded, key = { "stop/${it.id}" }) { Column(Modifier.padding(vertical = 8.dp)) { IncidentRow(here, it, teams) } }
                if (next != null) item("older") {
                    OutlineButton(if (paging.busy) "Loading…" else "Load older", Modifier.padding(top = 8.dp), enabled = !paging.busy) {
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

/** Costs on a phone: another month or the last days, by bot and by day. */
@Composable
internal fun PhoneCosts(here: Here) {
    var period by rememberSaveable(here.company.id) { mutableStateOf("this_month") }
    val (from, to) = spendingRange(period, here.all.now)
    val byAgent = if (period == "this_month") here.all.costs else
        rememberLive(here.computer, here.key("costs/agent/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to) }
    val byDay = rememberLive(here.computer, here.key("costs/day/$from/$to"), SpendingChanges::costs) { here.api.spending.costs(from, to, "day") }
    Screen(here.onBack) {
        item("title") {
            PageTitle("Day by day")
            Filters(listOf(Filter("this_month", "This month"), Filter("last_month", "Last month"), Filter("last_7_days", "Last 7 days")), period, { period = it }, over = 6.dp)
        }
        live(byAgent, "Loading costs…") { agents ->
            live(byDay, "Loading costs…") { days ->
                if (agents.isEmpty()) item("none") {
                    Empty("No usage in this period", "Costs appear here once agents run. Try another period if you expected to see something.", Lucide.Coins)
                } else {
                    item("total") {
                        val total = totalCosts(agents)
                        Figure(spentWords(total), "${utcDay(from)} to ${utcDay(to - 1)}")
                        Note(listOfNotNull(aboutSpend(agents)?.let { "$it." }, "Days begin at 00:00 UTC.", ROUNDED_UP.takeIf { total.pricedE7 > 0 }).joinToString(" "), Modifier.padding(top = 8.dp))
                        Label("By agent")
                    }
                    val mine = bySpender(agents)
                    val most = mine.maxOf { (_, rows) -> totalCosts(rows).countedE7 }
                    items(mine, key = { "spent/${it.first}" }) { (id, rows) -> AgentSpend(here, id, rows, most) }
                    val each = days.groupBy { it.day.orEmpty() }.toList().sortedByDescending { it.first }
                    val top = each.maxOfOrNull { (_, rows) -> totalCosts(rows).countedE7 } ?: 0
                    item("days") { Label("By day") }
                    items(each, key = { "day/${it.first}" }) { (day, rows) ->
                        DaySpend(day, rows, top)
                    }
                }
            }
        }
    }
}

/** The rows of each agent, who spent most first. */
internal fun bySpender(rows: List<CostRow>): List<Pair<String, List<CostRow>>> =
    rows.groupBy { it.agentId ?: if (it.source == "operator") OPERATOR else NOBODY }.toList().sortedByDescending { (_, mine) -> totalCosts(mine).countedE7 }

/** Those of [agents] who spent nothing share one sentence. */
internal fun quietWords(rest: List<Agent>, agents: List<Agent>, month: String): String? = when {
    rest.isEmpty() -> null
    rest.size == agents.size -> "Nobody has spent anything in $month."
    rest.size == 1 -> "${rest[0].name} has spent nothing in $month."
    rest.size == 2 -> "${rest[0].name} and ${rest[1].name} have spent nothing in $month."
    else -> "${rest.size} others have spent nothing in $month."
}

internal const val OPERATOR = "operator"
internal const val NOBODY = "nobody"

private fun teamSubject(team: Team) = BudgetSubject("team", team.id, team.name, "the people of ${team.name} and its teams")

/** The one large number, as large as there is room for. */
@Composable
internal fun Figure(amount: String, of: String) = FlowRow(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp)) {
    val size = (if (Zh.desk) 60f else if (largeLetters) 34f else 50f) * minOf(1f, 9f / amount.length)
    Text(amount, Modifier.alignByBaseline(), Zh.type.figure.copy(fontSize = size.sp), maxLines = 1)
    Text(of, Modifier.alignByBaseline(), Zh.type.body.copy(fontSize = 16.sp), Zh.colors.textSecondary)
}

/** The month as one number with what it is out of, how full that is, and what the number leaves out. */
@Composable
internal fun MonthSpend(rows: List<CostRow>, company: Budget?, month: String) {
    val total = totalCosts(rows)
    Figure(spentWords(total), when {
        company == null -> "in $month"
        total.countedE7 == 0L && total.hasUnpriced -> "the budget is ${money(company.limitE7)}"
        else -> "of ${money(company.limitE7)} in $month"
    })
    if (company != null) {
        val how = budgetStatus(company, total.countedE7)
        BudgetBar(how.percent, "${how.percent}% of the company budget used", Modifier.padding(top = 10.dp), warnAt = company.warnPercent, height = 8.dp)
    }
    aboutSpend(rows)?.let {
        val why = if (total.hasUnpriced) "What has no price is in none of these amounts." else "Estimates are for runs that ended without saying what they used."
        Note("$it. $why", Modifier.padding(top = 8.dp))
    }
}

/** A name, what it is, and the amount at the end of the line. */
@Composable
internal fun Amount(name: String, role: String?, amount: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Text(name, Modifier.alignByBaseline(), Zh.type.strong)
        if (!role.isNullOrBlank() && !largeLetters) Text(role, Modifier.weight(1f).alignByBaseline(), Zh.type.small, Zh.colors.textMuted, maxLines = 1)
    }
    Text(amount, Modifier.alignByBaseline(), Zh.type.strong, maxLines = 1)
}

/** How much of the largest one it is. The amount over it says the number. */
@Composable
internal fun SpentPart(amount: Long, most: Long) {
    if (amount <= 0 || most <= 0) return
    Box(Modifier.padding(top = 5.dp, bottom = 3.dp).fillMaxWidth().height(5.dp).clip(corner(3.dp)).background(Zh.colors.current)) {
        Box(Modifier.fillMaxWidth((amount.toFloat() / most).coerceIn(0.02f, 1f)).fillMaxHeight().clip(corner(3.dp)).background(Zh.colors.textSecondary))
    }
}

@Composable
internal fun AgentSpend(here: Here, id: String, rows: List<CostRow>, most: Long) {
    val all = here.all
    val agent = all.known(id)
    val name = when (id) { OPERATOR -> "Operator"; NOBODY -> "No agent"; else -> agent?.name ?: "Agent ${id.take(8)}" }
    val total = totalCosts(rows)
    val open = if (agent != null && agent.deletedAt == null) Modifier.press(shape = InputShape) { here.go(AgentRoute(id)) } else Modifier
    Row(
        Modifier.fillMaxWidth().wider(10.dp).then(open).semantics(mergeDescendants = true) {}.heightIn(min = 60.dp).padding(start = 6.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(44.dp).heightIn(min = 40.dp), Alignment.Center) { AgentFace(id.takeIf { agent != null }, name, mood = all.cast[id]?.mood, size = 37.dp) }
        Column(Modifier.weight(1f).padding(top = 3.dp)) {
            Amount(name, if (id == OPERATOR) "Looks after the company" else agent?.title, spentWords(total))
            SpentPart(total.countedE7, most)
            aboutSpend(rows)?.let { Note(it) }
            for (hold in agent?.let { agentHolds(it, all.now) }.orEmpty().filter { it.spending }) Note(if (Zh.desk) "${hold.title} ${hold.ends}" else hold.title, color = if (hold.needsYou) Zh.colors.light else Zh.colors.textSecondary)
        }
    }
}

/** What one UTC day cost. */
@Composable
internal fun DaySpend(day: String, rows: List<CostRow>, most: Long) = Column(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
    val operator = totalCosts(rows.filter { it.agentId == null && it.source == "operator" })
    val total = totalCosts(rows)
    Amount(runCatching { LocalDate.parse(day) }.getOrNull()?.let { utcDay(it.toEpochDays() * 86_400_000L) } ?: "Unknown day", null, spentWords(total))
    SpentPart(total.countedE7, most)
    listOfNotNull(aboutSpend(rows), "${money(operator.countedE7)} by the operator".takeIf { operator.countedE7 > 0 }).takeIf { it.isNotEmpty() }?.let { Note(it.joinToString(". ")) }
}

/** One budget: what may be spent, how much of it is, what happens then, and the button that changes it. */
@Composable
private fun BudgetLine(name: String, budget: Budget?, counted: Long, without: String, main: Boolean = false, edit: () -> Unit) {
    val words: @Composable (Modifier) -> Unit = { modifier -> Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(name, style = Zh.type.strong)
        if (budget == null) Note("No budget. $without", color = Zh.colors.textSecondary)
        else {
            val how = budgetStatus(budget, counted)
            Note("${money(budget.limitE7)} a month, ${how.percent}% used.", color = Zh.colors.textSecondary)
            when (how.level) {
                BudgetLevel.OK -> Note("Warns at ${budget.warnPercent}%. " + if (budget.hardStop) "At the limit no new run starts." else "It never stops runs.")
                BudgetLevel.WARNING -> Note("Warning point reached. " + if (budget.hardStop) "At the limit no new run starts." else "It never stops runs.", color = Zh.colors.textSecondary)
                BudgetLevel.OVER -> Note(if (budget.hardStop) "Limit reached. No new run starts until you raise it or the month ends." else "Limit reached. It never stops runs.", color = if (budget.hardStop) Zh.colors.light else Zh.colors.textSecondary)
            }
            if (how.blocksNewRuns) Note("What is held back for a run does not fit under it any more.", color = Zh.colors.textSecondary)
        }
    } }
    val word = if (budget == null) "Set a budget" else "Change"
    val said = Modifier.semantics { contentDescription = "${if (budget == null) "Set a budget" else "Change budget"}: $name" }
    val button: @Composable () -> Unit = { if (main) MainButton(word, said, onClick = edit) else OutlineButton(word, said, onClick = edit) }
    val room = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    if (largeLetters) Column(room, Arrangement.spacedBy(8.dp)) {
        words(Modifier)
        button()
    } else Row(room, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        words(Modifier.weight(1f))
        button()
    }
}

/** All budgets, and the way to one more. */
@Composable
internal fun BudgetLines(here: Here, current: Budgets, rows: List<CostRow>, edit: (BudgetSubject) -> Unit) {
    val agents = here.all.agentList
    val teams = here.all.teams.value.orEmpty()
    val company = current.budgets.find { it.scope == "company" }
    BudgetLine("The whole company", company, totalCosts(rows).countedE7, "Nothing stops runs on total spend.", main = company == null) { edit(BudgetSubject("company", null, "company", "the whole company")) }
    for (agent in agents) current.budgets.find { it.agentId == agent.id }?.let { budget ->
        BudgetLine(agent.name, budget, totalCosts(rows.filter { it.agentId == agent.id }).countedE7, "") { edit(BudgetSubject("agent", agent.id, agent.name, agent.name)) }
    }
    for (team in teams) current.budgets.find { it.teamId == team.id }?.let { budget ->
        val people = teamPeople(team.id, agents, teams).map { it.id }.toSet()
        BudgetLine("${teamPath(team, teams)}, ${people.size} ${if (people.size == 1) "agent" else "agents"}", budget, totalCosts(rows.filter { it.agentId in people }).countedE7, "") { edit(teamSubject(team)) }
    }
    val without = agents.filter { agent -> current.budgets.none { it.agentId == agent.id } }.map { BudgetSubject("agent", it.id, it.name, it.name) } +
        teams.filter { team -> current.budgets.none { it.teamId == team.id } }.map(::teamSubject)
    if (without.isNotEmpty()) OneMore(without, edit)
    Note("A budget is for one month. The next begins on ${utcDay(utcMonthStart(here.all.now, 1))} at 00:00 UTC.", Modifier.padding(top = 6.dp))
}

/** Those without a budget of their own share one line. */
@Composable
private fun OneMore(subjects: List<BudgetSubject>, edit: (BudgetSubject) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PlainButton("Budget for one agent or team", Modifier.wider(9.dp), icon = Lucide.Plus) { open = true }
        if (open) Menu("Budget for", { open = false }, end = false) {
            for (subject in subjects) MenuItem(subject.name, { open = false; edit(subject) }, if (subject.scope == "team") Lucide.Users else Lucide.User)
        }
    }
}

@Composable
internal fun WindowLine(window: UsageWindow, now: Long) = Column(Modifier.padding(vertical = 8.dp)) {
    val percent = window.usedPercent.roundToInt()
    val name = "${adapterLabel(window.adapter)}, ${windowLabel(window.label).replaceFirstChar(Char::lowercase)}"
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Text(name, Modifier.weight(1f), Zh.type.strong)
        Text("$percent%", style = Zh.type.strong)
    }
    BudgetBar(percent, "$name: $percent% used", Modifier.padding(top = 5.dp, bottom = 3.dp), height = 5.dp)
    val end = windowHoldEnd(window)
    val resets = window.resetsAt
    Note(
        when {
            end != null && end > now -> "Full. Its agents wait until ${pointWords(end, now)}."
            resets != null && resets > now -> "Resets: ${pointWords(resets, now)}."
            else -> "Seen ${agoWords(window.observedAt, now)}."
        },
    )
}
