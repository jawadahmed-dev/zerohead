package app.zerohead.mobile.screens.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.spending
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Dollars
import app.zerohead.mobile.lib.SetupStep
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.parseDollars
import app.zerohead.mobile.lib.plainDollars
import app.zerohead.mobile.model.SpendFault
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.SheetTone
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.screens.memory.NewMemoryPageRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.work.ActivityRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** Lets runs start again after spend could not be recorded. */
@Composable
internal fun AcknowledgeSheet(here: Here, fault: SpendFault, onClose: () -> Unit) {
    val work = rememberWork {
        if ((it as? ApiError)?.code == "conflict") "This fault was already acknowledged, maybe from another device." else it.words("Could not acknowledge the fault.")
    }
    Sheet(
        "Acknowledge the spend fault?", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton(if (work.busy) "Acknowledging…" else "Confirm acknowledge", enabled = !work.busy) {
                work.run {
                    here.api.spending.acknowledgeFault()
                    here.all.budgets.refresh()
                    onClose()
                }
            }
        },
    ) {
        TicketText(
            "Spend could not be recorded for this company, so no run can start. Acknowledging lets runs start again. The spend that was not recorded " +
                "is not reconstructed and stays missing from this month's total. Raising a budget does not clear this.",
        )
        if (fault.detail.isNotEmpty()) Exact(fault.detail, Modifier.padding(top = 10.dp))
        TextLink("See what happened in Activity") {
            onClose()
            here.go(ActivityRoute)
        }
    }
}

/** Sets, changes or removes one monthly budget (`BudgetForm`). What is typed stays until it is saved. */
@Composable
internal fun BudgetSheet(here: Here, about: HomeSheet.RaiseBudget, onClose: () -> Unit) {
    val budget = about.budget
    var limit by remember { mutableStateOf(budget?.let { plainDollars(it.limitE7) }.orEmpty()) }
    var warn by remember { mutableStateOf("${budget?.warnPercent ?: 80}") }
    var stops by remember { mutableStateOf(budget?.hardStop ?: true) }
    var held by remember { mutableStateOf(budget?.let { plainDollars(it.reservationE7) } ?: "0.50") }
    var checked by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val work = rememberWork {
        it.words(if (removing) "Could not remove the budget." else "Could not save the budget.") +
            if (removing) " The budget is unchanged." else " Nothing was changed; what you typed is still here."
    }
    val limitIs = parseDollars(limit)
    val heldIs = parseDollars(held)
    val warnIs = warn.trim().toIntOrNull()?.takeIf { it in 1..100 }
    val spending = here.api.spending
    fun done() {
        here.all.budgets.refresh()
        onClose()
    }
    fun save() {
        checked = true
        if (limitIs is Dollars.Ok && heldIs is Dollars.Ok && warnIs != null) work.run {
            spending.setBudget(about.scope, about.id, limitIs.e7, warnIs, stops, heldIs.e7)
            done()
        }
    }
    Sheet(
        if (about.scope == "company") "Raise the company budget" else "Raise ${about.name}'s budget", onClose,
        "A monthly limit on what ${about.name} may spend. Months start and end at 00:00 UTC." + budget?.let { " Now: ${money(it.limitE7)} a month." }.orEmpty(),
        if (removing) SheetTone.CALM else SheetTone.NORMAL, busy = work.busy, error = work.error,
        out = {
            if (removing) PlainButton("Keep budget", enabled = !work.busy) { removing = false }
            else PlainButton("Cancel", enabled = !work.busy, onClick = onClose)
        },
        more = if (budget != null && !removing) ({ PlainButton("Remove budget", enabled = !work.busy) { removing = true } }) else null,
        main = {
            if (removing && budget != null) OutlineButton(if (work.busy) "Removing…" else "Confirm remove", enabled = !work.busy) {
                work.run {
                    spending.deleteBudget(budget.id)
                    done()
                }
            } else MainButton(if (work.busy) "Saving…" else if (budget != null) "Save budget" else "Set budget", enabled = !work.busy, onClick = { save() })
        },
    ) {
        if (removing) {
            TicketText("This removes the monthly limit on what ${about.name} may spend. Agents it holds can run again. Any other budget still applies.")
            return@Sheet
        }
        val dollars = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        Field(
            "Monthly limit (dollars)", hint = "Only priced usage counts. Usage with no price reported is never added in.",
            error = (limitIs as? Dollars.Wrong)?.why?.takeIf { checked },
        ) { Input(limit, { limit = it }, "Monthly limit (dollars)", placeholder = "25.00", enabled = !work.busy, options = dollars) }
        Field(
            "Warn at (percent of the limit)", hint = "One warning is recorded and you get a notification when spend reaches this point.",
            error = "Enter a whole number from 1 to 100.".takeIf { checked && warnIs == null },
        ) { Input(warn, { warn = it }, "Warn at (percent of the limit)", enabled = !work.busy, options = KeyboardOptions(keyboardType = KeyboardType.Number)) }
        Check(
            "Stop runs when the limit is reached", stops, { stops = it }, enabled = !work.busy,
            hint = if (stops) "Agents under this budget are held and start no new run until the month rolls over or you raise the limit. A run already going finishes."
            else "Off: reaching the limit only warns. Nothing is held.",
        )
        Field(
            "Held back per run (dollars)", hint = "A run starts only if spend so far plus this amount still fits under the limit. It is a safety margin, not a charge.",
            error = (heldIs as? Dollars.Wrong)?.why?.takeIf { checked },
        ) { Input(held, { held = it }, "Held back per run (dollars)", enabled = !work.busy, options = dollars) }
    }
}

/** The first steps, from More while some are left. */
@Composable
internal fun SetupSheet(here: Here, onClose: () -> Unit) {
    val steps = here.all.setup.orEmpty()
    Sheet(
        "Setup", onClose, "${capitalize(countWord(steps.size))} first steps. Each is done once it exists.", SheetTone.BIG,
        out = { PlainButton("Close", onClick = onClose) },
    ) {
        Column(Modifier.padding(top = 12.dp)) {
            Hairline()
            for ((step, done) in steps) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Icon(if (done) Lucide.CheckCircle2 else Lucide.Circle, size = 16.dp, color = if (done) Zh.colors.textSecondary else Zh.colors.textMuted)
                    Text(
                        step.label, Modifier.weight(1f).semantics { contentDescription = "${step.label}, ${if (done) "done" else "not done yet"}" },
                        color = if (done) Zh.colors.textMuted else Zh.colors.text,
                    )
                    if (done) Note("Done") else OutlineButton("Go") {
                        onClose()
                        here.go(
                            when (step) {
                                SetupStep.AGENT -> NewAgentRoute
                                SetupStep.TASK -> NewTaskRoute()
                                SetupStep.MEMORY -> NewMemoryPageRoute()
                            },
                        )
                    }
                }
                Hairline()
            }
        }
    }
}
