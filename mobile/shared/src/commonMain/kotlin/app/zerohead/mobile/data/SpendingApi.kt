package app.zerohead.mobile.data

import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.AdapterCooldown
import app.zerohead.mobile.model.IncidentPage
import app.zerohead.mobile.model.UsageWindow
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.spending get() = SpendingApi(this)
val Computer.usage get() = UsageApi(this)

class SpendingApi internal constructor(private val company: CompanyApi) {
    suspend fun budgets(): Budgets = company.read("budgets.list").whole()
 
    suspend fun incidents(before: String? = null): IncidentPage = company.read("budgets.incidents") {
        put("limit", 25)
        before?.let { put("before", it) }
    }.whole()

    /** [from] up to and without [to], in epoch milliseconds. By `agent` or by `day`. */
    suspend fun costs(from: Long, to: Long, by: String = "agent"): List<CostRow> = company.read("costs.summary") {
        put("from", from)
        put("to", to)
        put("group_by", by)
    }.field("rows")

    /** [scope] is `company`, `team` or `agent`, with the [id] of the latter two. */
    suspend fun setBudget(scope: String, id: String?, limitE7: Long, warnPercent: Int, hardStop: Boolean, reservationE7: Long): Budget =
        company.change("budgets.set") {
            put("scope", scope)
            if (scope == "agent") put("agent_id", id)
            if (scope == "team") put("team_id", id)
            put("limit_e7", limitE7)
            put("warn_percent", warnPercent)
            put("hard_stop", hardStop)
            put("reservation_e7", reservationE7)
        }.field("budget")

    suspend fun deleteBudget(budget: String) {
        company.change("budgets.delete") { put("budget_id", budget) }
    }

    /** Lets runs start again after spend could not be recorded. */
    suspend fun acknowledgeFault() {
        company.change("budgets.acknowledge_fault")
    }
}

class UsageApi internal constructor(private val computer: Computer) {
    suspend fun windows(): List<UsageWindow> = computer.read("usage.windows").field("windows")

    suspend fun clearWindow(adapter: String, label: String): List<UsageWindow> = computer.change("usage.clear") {
        put("adapter", adapter)
        put("label", label)
    }.field("windows")

    suspend fun cooldowns(): List<AdapterCooldown> = computer.read("fallback.cooldowns").field("cooldowns")

    suspend fun clearCooldown(adapter: String, model: String): List<AdapterCooldown> = computer.change("fallback.clear_cooldown") {
        put("adapter", adapter)
        if (model.isNotEmpty()) put("model_key", model)
    }.field("cooldowns")
}

object SpendingChanges {
    fun windows(event: ServerEvent) = event.name.startsWith("usage.") || event.name == "run.finished"
    fun cooldowns(event: ServerEvent) = event.name == "fallback.changed"
    fun incidents(event: ServerEvent) = event.name == "budget.incident"

    fun budgets(event: ServerEvent) = event.name.startsWith("budget.") || event.name == "agent.deleted" || event.name == "team.deleted"

    fun costs(event: ServerEvent) = event.name == "run.started" || event.name == "run.finished" || event.name.startsWith("budget.")
}
