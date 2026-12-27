package app.zerohead.mobile.data

import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.spending get() = SpendingApi(this)

class SpendingApi internal constructor(private val company: CompanyApi) {
    suspend fun budgets(): Budgets = company.read("budgets.list").whole()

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

object SpendingChanges {
    fun budgets(event: ServerEvent) = event.name.startsWith("budget.") || event.name == "agent.deleted" || event.name == "team.deleted"

    fun costs(event: ServerEvent) = event.name == "run.started" || event.name == "run.finished" || event.name.startsWith("budget.")
}
