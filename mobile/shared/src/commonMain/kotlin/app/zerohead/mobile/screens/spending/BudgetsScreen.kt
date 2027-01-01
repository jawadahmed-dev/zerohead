package app.zerohead.mobile.screens.spending

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

internal data class BudgetSubject(val scope: String, val id: String?, val name: String, val words: String)

/** In a window: Spending, and on its line which part of it. */
@Composable
internal fun SpendingTitle(here: Here, selected: String) = TitleLine("Spending") {
    Inset(listOf(Option("budgets", "This month"), Option("costs", "Day by day"), Option("usage", "Subscriptions")), selected, {
        when (it) {
            "budgets" -> if (here.nav.previousBackStackEntry?.destination?.hasRoute<SpendingRoute>() == true) here.back()
                else here.replace(SpendingRoute)
            "costs" -> if (selected == "budgets") here.go(CostsRoute) else here.replace(CostsRoute)
            "usage" -> if (selected == "budgets") here.go(UsageRoute) else here.replace(UsageRoute)
        }
    }, quiet = true)
}

@Composable
internal fun spendingBack(here: Here): (() -> Unit)? =
    here.onBack.takeUnless { here.nav.previousBackStackEntry?.destination?.hasRoute<SpendingRoute>() == true }

@Composable
fun BudgetsScreen(here: Here) {
    if (Zh.desk) DeskSpending(here) else PhoneSpending(here)
}

@Composable
internal fun IncidentRow(here: Here, incident: BudgetIncident, teams: List<Team>) {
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
internal fun SpendFaultCard(here: Here, fault: SpendFault, refresh: () -> Unit) {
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
