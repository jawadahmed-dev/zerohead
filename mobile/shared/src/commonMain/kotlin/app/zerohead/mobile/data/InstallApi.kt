package app.zerohead.mobile.data

import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.OpenRouterStatus
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.model.WaitingRuns
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val Computer.install get() = InstallApi(this)
val CompanyApi.waiting get() = WaitingApi(this)

/** What belongs to the whole computer and to no company: Settings, the agents' tools, updates. */
class InstallApi internal constructor(private val computer: Computer) {
    suspend fun tools(): List<HarnessInfo> = computer.read("harness.list").field("harnesses")

    suspend fun openRouter(): OpenRouterStatus = computer.read("openrouter.status").whole()

    suspend fun updates(): UpdateStatus = computer.read("update.status").whole()

    /* A phone only reads. The desktop app also does these. */

    suspend fun checkForUpdate(): UpdateStatus = computer.change("update.check").whole()

    suspend fun update(): UpdateStatus = computer.change("update.apply").whole()

    suspend fun updateMode(mode: String): UpdateStatus = computer.change("update.set_mode") { put("mode", mode) }.whole()
}

/** The runs of one company that wait for something of the computer's. */
class WaitingApi internal constructor(private val company: CompanyApi) {
    suspend fun forTools(): List<WaitingRuns> = company.read("harness.waiting").field("agents")

    suspend fun forOpenRouter(): List<WaitingRuns> = company.read("openrouter.waiting").field("agents")
}

object InstallChanges {
    fun openRouter(event: ServerEvent) = event.name == "openrouter.changed"

    fun updates(event: ServerEvent) = event.name == "update.changed"

    fun settings(event: ServerEvent) = event.name == "instance.settings_changed"
}
