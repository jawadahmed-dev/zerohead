package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hasRoute
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Tiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private data class BudgetSubject(val scope: String, val id: String?, val name: String, val words: String)

@Composable
internal fun SpendingTabs(here: Here, selected: String) {
    Inset(listOf(Option("budgets", "Budgets"), Option("costs", "Costs"), Option("usage", "Usage")), selected, {
        when (it) {
            "budgets" -> if (here.nav.previousBackStackEntry?.destination?.hasRoute<SpendingRoute>() == true) here.back()
                else here.replace(SpendingRoute)
            "costs" -> if (selected == "budgets") here.go(CostsRoute) else here.replace(CostsRoute)
            "usage" -> if (selected == "budgets") here.go(UsageRoute) else here.replace(UsageRoute)
        }
    }, if (Zh.desk) Modifier.padding(bottom = 22.dp).widthIn(max = 420.dp) else Modifier.padding(bottom = 16.dp), raised = true)
}

@Composable
internal fun spendingBack(here: Here): (() -> Unit)? =
    here.onBack.takeUnless { here.nav.previousBackStackEntry?.destination?.hasRoute<SpendingRoute>() == true }

@Composable
internal fun SpendingHeading(title: String, detail: String) {
    if (Zh.desk) return Say(title, detail, Modifier.padding(bottom = 18.dp))
    Text(title, style = Zh.type.field.copy(fontSize = 18.sp, fontWeight = FontWeight(650)))
    Note(detail, Modifier.padding(top = 4.dp, bottom = 16.dp))
}

@Composable
fun BudgetsScreen(here: Here) {
    val budgets = here.all.budgets
    val costs = here.all.costs
    val teams = here.all.teams.value.orEmpty()
    val agents = here.all.agentList
    val incidents = rememberLive(here.computer, here.key("budget/incidents"), SpendingChanges::incidents) { here.api.spending.incidents() }
    val paging = rememberWork()
    var older by remember(here.api) { mutableStateOf<List<IncidentPage>>(emptyList()) }
    var editing by remember(here.api) { mutableStateOf<BudgetSubject?>(null) }
    val date = Instant.fromEpochMilliseconds(here.all.now).toLocalDateTime(TimeZone.UTC)
    val month = date.month.name.lowercase().replaceFirstChar(Char::titlecase)
    val desk = Zh.desk
    Screen(here.onBack, wide = if (desk) Wide.LIST else Wide.WORDS) {
        item {
            SpendingTabs(here, "budgets")
            SpendingHeading("Spending", "$month ${date.year} (months run on UTC). New month starts ${utcDate(utcMonthStart(here.all.now, 1))}.")
        }
        live(budgets, "Loading budgets…") { current ->
            current.fault?.let { fault -> item { SpendFaultCard(here, fault, budgets::refresh) } }
            live(costs, "Loading budgets…") { all ->
                val total = totalCosts(all)
                val companyBudget = current.budgets.find { it.scope == "company" }
                if (total.hasUnpriced) item {
                    Alert("Some usage has no price reported: ${countTokens(all.sumOf { it.unpricedInputTokens })} input and " +
                        "${countTokens(all.sumOf { it.unpricedOutputTokens })} output tokens this month. It is shown as tokens, never as \$0.00, and it is not counted in any dollar total or budget below.",
                        Modifier.padding(bottom = 12.dp), AlertTone.WARNING)
                }
                if (total.hasEstimated) item {
                    Alert("Estimates (${money(total.estimatedE7)}) come from runs that ended without reporting usage. They are shown separately from priced spend and counted against budgets below.",
                        Modifier.padding(bottom = 12.dp), AlertTone.WARNING)
                }
                item {
                    BudgetCard("Company, this month", companyBudget, all, "priced spend",
                        "No company budget: nothing stops runs on total spend. Set one to get a warning and a stop.", company = true) {
                        editing = BudgetSubject("company", null, "company", "the whole company")
                    }
                }
                val operator = all.filter { it.agentId == null && it.source == "operator" }
                if (operator.isNotEmpty()) item {
                    Label("Operator")
                    Card {
                        SpendAmounts(operator, null, "priced")
                        Note("Company inspection and planning turns. Counted against the company budget.")
                    }
                }
                item { Label("By agent") }
                if (agents.isEmpty()) item {
                    Empty("No agents yet", "Hire an agent first. Each agent can have its own monthly budget.", Lucide.Wallet) {
                        TextLink("Go to agents") { here.sections.open(Section.TEAM) }
                    }
                }
                val ofAgent: @Composable (Agent) -> Unit = { agent ->
                    BudgetCard(agent.name, current.budgets.find { it.agentId == agent.id }, all.filter { it.agentId == agent.id }, "priced",
                        "No budget of its own." + if (companyBudget != null) " The company budget still applies." else "",
                        open = { here.go(AgentRoute(agent.id)) }, holds = agent.holds.map { it.type }, notes = agentHolds(agent, here.all.now).filter { it.spending }) {
                        editing = BudgetSubject("agent", agent.id, agent.name, agent.name)
                    }
                }
                if (desk) item { Tiles(agents.size) { ofAgent(agents[it]) } } else items(agents, key = { "budget/${it.id}" }) { ofAgent(it) }
                if (teams.isNotEmpty()) item { Label("By team") }
                val ofTeam: @Composable (Team) -> Unit = { team ->
                    val people = teamPeople(team.id, agents, teams).map { it.id }.toSet()
                    BudgetCard(teamPath(team, teams), current.budgets.find { it.teamId == team.id }, all.filter { it.agentId in people },
                        "counted · ${people.size} ${if (people.size == 1) "agent" else "agents"}, with its teams",
                        "No team budget. Its people's own budgets and the company's still apply.", team = true) {
                        editing = BudgetSubject("team", team.id, team.name, "the people of ${team.name} and its teams")
                    }
                }
                if (desk) item { Tiles(teams.size) { ofTeam(teams[it]) } } else items(teams, key = { "team-budget/${it.id}" }) { ofTeam(it) }
            }
        }
        item { Label("Budget incidents") }
        live(incidents, "Loading incidents…") { first ->
            val loaded = (listOf(first) + older).flatMap { it.incidents }.distinctBy { it.id }
            if (loaded.isEmpty()) item { Card { Note("No warnings or stops yet. One is recorded when spend reaches a warning point or a limit.") } }
            else item {
                Card {
                    loaded.forEachIndexed { index, incident ->
                        if (index > 0) Hairline()
                        IncidentRow(here, incident, teams)
                    }
                }
            }
            val next = (older.lastOrNull() ?: first).nextBefore
            if (next != null) item {
                OutlineButton(if (paging.busy) "Loading…" else "Load older", Modifier.padding(top = 12.dp), enabled = !paging.busy) {
                    paging.run { older = older + here.api.spending.incidents(next) }
                }
                Trouble(paging.error)
            }
        }
    }
    editing?.let { subject ->
        val budget = budgets.value?.budgets?.find { it.scope == subject.scope && (it.agentId ?: it.teamId) == subject.id }
        BudgetSheet(here, subject.scope, subject.id, subject.name, subject.words, budget, { editing = null }) {
            budgets.refresh()
            here.all.agents.refresh()
            incidents.refresh()
        }
    }
}

@Composable
private fun BudgetCard(
    title: String, budget: Budget?, rows: List<CostRow>, words: String, without: String,
    company: Boolean = false, team: Boolean = false, open: (() -> Unit)? = null,
    holds: List<String> = emptyList(), notes: List<HoldNote> = emptyList(), edit: () -> Unit,
) {
    val total = totalCosts(rows)
    val spent = "${if (total.countedE7 == 0L && total.hasUnpriced) "no priced usage" else money(total.countedE7)} $words"
    if (Zh.desk) return Card {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                if (open == null) Text(title, style = Zh.type.strong) else CenterLine(Modifier.press(onClick = open).widthIn(min = Finger)) { Text(title, style = Zh.type.strong) }
                if (company) {
                    val none = total.pricedE7 == 0L && total.hasUnpriced
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (none) "no priced usage" else money(total.pricedE7), Modifier.alignByBaseline(), Zh.type.field.copy(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight(650)))
                        Note(listOfNotNull("priced spend".takeUnless { none }, budget?.let { "of ${money(it.limitE7)}" }).joinToString(" "), Modifier.alignByBaseline())
                    }
                    if (total.hasEstimated) Note("+ ${money(total.estimatedE7)} estimated (${money(total.countedE7)} counted against budget)")
                    if (total.pricedE7 > 0) Note(ROUNDED_UP)
                } else if (team) Text(spent + budget?.let { " · of ${money(it.limitE7)}" }.orEmpty()) else SpendAmounts(rows, budget, words)
            }
            val act = if (budget == null) "Set a budget" else "Change budget"
            val named = Modifier.semantics { contentDescription = "$act: $title" }
            if (company && budget == null) MainButton(act, named, icon = Lucide.Plus, onClick = edit)
            else PlainButton(act, named, icon = if (budget == null) Lucide.Plus else Lucide.Pencil, onClick = edit)
        }
        if (budget == null) Note(without) else BudgetProgress(budget, total.countedE7)
        for (hold in notes) Alert("${hold.title} ${hold.ends}", tone = AlertTone.WARNING)
    }
    Card(Modifier.padding(bottom = 10.dp)) {
        if (open == null) Text(title, style = Zh.type.body.copy(fontWeight = FontWeight(650))) else TextLink(title, onClick = open)
        if (team) {
            Text(spent + (budget?.let { " · of ${money(it.limitE7)}" } ?: ""))
        } else SpendAmounts(rows, budget, words, company)
        if (company && total.pricedE7 > 0) Note(ROUNDED_UP)
        if (company && budget == null) MainButton("Set a budget", icon = Lucide.Plus, onClick = edit)
        else OutlineButton(if (budget == null) "Set a budget" else "Change budget", icon = if (budget == null) Lucide.Plus else Lucide.Pencil, onClick = edit)
        if (budget == null) Note(without) else BudgetProgress(budget, total.countedE7)
        HoldWords(holds)
    }
}

@Composable
private fun HoldWords(holds: List<String>) = holds.distinct().mapNotNull {
    when (it) {
        "spend_fault" -> "Spend could not be recorded."
        "budget_reached" -> "A monthly budget holds this agent."
        "budget_reserved" -> "The amount held back per run does not fit under the budget."
        else -> null
    }
}.forEach { Alert(it, tone = AlertTone.WARNING) }

@Composable
private fun SpendAmounts(rows: List<CostRow>, budget: Budget?, pricedWords: String, company: Boolean = false) {
    val total = totalCosts(rows)
    val noPrice = total.pricedE7 == 0L && total.hasUnpriced
    val limit = budget?.let { if (noPrice) " (budget ${money(it.limitE7)})" else " of ${money(it.limitE7)}" }.orEmpty()
    Text(if (noPrice) "no priced usage$limit" else "${money(total.pricedE7)} $pricedWords$limit")
    if (total.hasEstimated) Note("+ ${money(total.estimatedE7)} estimated" + if (company) " (${money(total.countedE7)} counted against budget)" else "")
    if (total.hasUnpriced && !company) Note("no price reported: ${countTokens(rows.sumOf { it.unpricedInputTokens })} in / ${countTokens(rows.sumOf { it.unpricedOutputTokens })} out tokens")
}

@Composable
internal fun BudgetProgress(budget: Budget, counted: Long) {
    val status = budgetStatus(budget, counted)
    val level = when (status.level) {
        BudgetLevel.OK -> "Within budget"
        BudgetLevel.WARNING -> "Warning point reached"
        BudgetLevel.OVER -> "Limit reached"
    }
    BudgetBar(status.percent, "$level · ${status.percent}%", warnAt = budget.warnPercent)
    Note("$level · ${status.percent}% · warns at ${budget.warnPercent}% · " +
        if (budget.hardStop) "stops runs at the limit" else "never stops runs")
    if (status.blocksNewRuns) Note("The amount held back per run does not fit under the budget.")
}

@Composable
private fun IncidentRow(here: Here, incident: BudgetIncident, teams: List<Team>) {
    Text(when (incident.kind) {
        "warning" -> "Warning point reached"
        "stop" -> "Limit reached: runs stopped"
        "blocked" -> "Run blocked by the budget"
        else -> incident.kind
    })
    val reserved = if (incident.kind == "blocked" && incident.reservationE7 > 0) " (${money(incident.reservationE7)} held back per run)" else ""
    Note("${money(incident.spendE7)} of ${money(incident.limitE7)} limit$reserved")
    val subject = when (incident.budgetScope) {
        "company" -> "Company budget"
        "team" -> teams.find { it.id == incident.budgetTeamId }?.let { "${it.name}'s budget" } ?: "A team budget"
        else -> incident.budgetAgentId?.let { "${here.all.nameOf(it)}'s budget" } ?: "An agent budget"
    }
    val held = if (incident.kind == "blocked" && incident.agentId != null) " · ${here.all.nameOf(incident.agentId)} held" else ""
    Note("$subject · ${incident.month} · ${utcWords(incident.createdAt)}$held")
}

@Composable
private fun SpendFaultCard(here: Here, fault: SpendFault, refresh: () -> Unit) {
    var confirming by remember(fault) { mutableStateOf(false) }
    Card(Modifier.padding(bottom = 12.dp)) {
        Text("Spend could not be recorded")
        Note("No new run will start in this company until you acknowledge this fault. Missing spend is not reconstructed.")
        Text(fault.detail, style = Zh.type.code)
        Note("Raised ${utcWords(fault.raisedAt)}")
        fault.runId?.let { TextLink("Open run") { here.go(RunRoute(it)) } }
        Button("Acknowledge", kind = ButtonKind.DANGER) { confirming = true }
    }
    if (confirming) ConfirmSheet(
        "Acknowledge this fault and allow runs to start again?",
        "Missing spend from the failed record is not reconstructed and will stay missing from the month's total.",
        "Confirm acknowledge", { confirming = false }, calm = true,
    ) {
        try {
            here.api.spending.acknowledgeFault()
            confirming = false
        } finally {
            refresh()
        }
    }
}

@Composable
internal fun BudgetSheet(
    here: Here, scope: String, id: String?, name: String, subject: String, budget: Budget?,
    close: () -> Unit, changed: () -> Unit,
) {
    val work = rememberWork()
    var limit by remember { mutableStateOf(budget?.let { plainDollars(it.limitE7) }.orEmpty()) }
    var warn by remember { mutableStateOf((budget?.warnPercent ?: 80).toString()) }
    var hardStop by remember { mutableStateOf(budget?.hardStop ?: true) }
    var reservation by remember { mutableStateOf(budget?.let { plainDollars(it.reservationE7) } ?: "0.50") }
    var remove by remember { mutableStateOf(false) }
    var validate by remember { mutableStateOf(false) }
    val parsedLimit = parseDollars(limit)
    val parsedReservation = parseDollars(reservation)
    val percent = warn.trim().takeIf { Regex("[0-9]{1,3}").matches(it) }?.toIntOrNull()?.takeIf { it in 1..100 }
    if (remove && budget != null) {
        ConfirmSheet("Remove budget", "This removes the monthly limit on what $subject may spend. Agents it holds can run again. Any other budget still applies.",
            "Confirm remove", { remove = false }, calm = true, out = "Keep budget") {
            here.api.spending.deleteBudget(budget.id)
            changed()
            close()
        }
    } else Sheet(
        "${if (budget == null) "Set" else "Change"} budget: $name", close,
        lead = "A monthly limit on what $subject may spend. Months start and end at 00:00 UTC." +
            (budget?.let { " Now: ${money(it.limitE7)} a month." } ?: ""),
        busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        more = if (budget == null) null else { { PlainButton("Remove budget", enabled = !work.busy) { remove = true } } },
        main = {
            MainButton(if (work.busy) "Saving…" else if (budget == null) "Set budget" else "Save budget", enabled = !work.busy) {
                validate = true
                if (parsedLimit is Dollars.Ok && parsedReservation is Dollars.Ok && percent != null) work.run {
                    here.api.spending.setBudget(scope, id, parsedLimit.e7, percent, hardStop, parsedReservation.e7)
                    changed()
                    close()
                }
            }
        },
    ) {
        Field("Monthly limit (dollars)", hint = "Only priced usage counts. Usage with no price reported is never added in.",
            error = if (validate) (parsedLimit as? Dollars.Wrong)?.why else null) {
            Input(limit, { limit = it }, "Monthly limit (dollars)", placeholder = "25.00", enabled = !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        Field("Warn at (percent of the limit)", hint = "One warning is recorded and you get a notification when spend reaches this point.",
            error = if (validate && percent == null) "Enter a whole number from 1 to 100." else null) {
            Input(warn, { warn = it }, "Warn at (percent of the limit)", enabled = !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Check("Stop runs when the limit is reached", hardStop, { hardStop = it }, enabled = !work.busy,
            hint = if (hardStop) "Agents under this budget are held and start no new run until the month rolls over or you raise the limit. A run already going finishes."
            else "Off: reaching the limit only warns. Nothing is held.")
        Field("Held back per run (dollars)", hint = "A run starts only if spend so far plus this amount still fits under the limit. It is a safety margin, not a charge.",
            error = if (validate) (parsedReservation as? Dollars.Wrong)?.why else null) {
            Input(reservation, { reservation = it }, "Held back per run (dollars)", enabled = !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
    }
}
