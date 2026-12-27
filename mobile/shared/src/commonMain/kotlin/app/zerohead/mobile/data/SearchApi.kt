package app.zerohead.mobile.data

import app.zerohead.mobile.model.*
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.*

val CompanyApi.search get() = SearchApi(this)

class SearchApi internal constructor(private val company: CompanyApi) {
    suspend fun messages(query: String, cursor: String? = null): BotSearchPage = company.read("bot_chats.search") {
        put("query", query)
        cursor?.let { put("cursor", it) }
    }.whole()

    suspend fun routines(): List<SearchRoutine> = company.read("routines.list").field("routines")

    suspend fun pauseRoutine(id: String) {
        company.change("routines.pause") { put("routine_id", id) }
    }

    suspend fun people(queries: List<String>): List<PeopleMatch> = company.read("people.resolve") {
        put("queries", JsonArray(queries.map(::JsonPrimitive)))
    }.field("results")

    suspend fun capture(
        title: String, text: String, people: Set<String>, newPeople: List<CapturePerson>,
        pending: Boolean, handoff: String?, agent: String?, dictated: Boolean,
    ): SavedCapture = company.change("capture.create") {
        if (title.isNotBlank()) put("title", title.trim())
        put("text", text.trim())
        put("source", if (dictated) "mobile_voice" else "mobile_text")
        put("people_paths", JsonArray(people.map(::JsonPrimitive)))
        putJsonArray("create_people") {
            newPeople.forEach { person ->
                addJsonObject {
                    put("name", person.name.trim())
                    person.email?.trim()?.takeIf { it.isNotEmpty() }?.let { put("email", it) }
                    person.role?.trim()?.takeIf { it.isNotEmpty() }?.let { put("role", it) }
                }
            }
        }
        put("disambiguation_pending", pending)
        handoff?.let { put("handoff_mode", it) }
        agent?.let { put("handoff_agent_id", it) }
    }.whole()

    suspend fun operator(): OperatorConfig = company.computer.read("operator.config_get").field("config")

    suspend fun ask(prompt: String, session: String?): OperatorTurnId = company.change("operator.ask") {
        put("prompt", prompt.trim())
        session?.let { put("session_id", it) }
    }.whole()

    suspend fun stop(turn: OperatorTurnId) {
        company.computer.change("operator.cancel") {
            put("session_id", turn.session)
            put("turn_id", turn.turn)
        }
    }

    suspend fun apply(id: String, indices: Set<Int>, force: Boolean): OperatorApply = company.change("operator.apply_plan") {
        put("plan_id", id)
        put("selected_op_indices", JsonArray(indices.sorted().map(::JsonPrimitive)))
        if (force) put("force_on_drift", true)
    }.whole()

    suspend fun promote(session: String): BotConversation = company.change("operator.promote") {
        put("session_id", session)
        put("with_bot", true)
    }.field("chat")
}

object SearchChanges {
    fun messages(event: ServerEvent) = event.name == "bot_chat.changed"
    fun routines(event: ServerEvent) = event.name.startsWith("routine.")
    fun operator(event: ServerEvent) = event.name.startsWith("operator.")
    fun people(event: ServerEvent) = event.name == "memory.changed"
}
