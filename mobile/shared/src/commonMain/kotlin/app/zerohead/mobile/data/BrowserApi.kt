package app.zerohead.mobile.data

import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.BrowserWatch
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

val CompanyApi.browser get() = BrowserApi(this)

/** The browser the bots of a company share: watching it, and taking it over. */
class BrowserApi internal constructor(private val company: CompanyApi) {
    /** One, or none when it is closed and nobody was asked to take it over. */
    suspend fun sessions(): List<BrowserSession> = company.read("browser.sessions").field<List<BrowserSession>>("sessions")
        .filter { it.companyId == company.id && (it.active || it.takeover != "none") }

    /** From here on `browser.frame` comes, until [unwatch] or the connection ends. One picture for each phone. */
    suspend fun watch(): BrowserWatch = company.read("browser.watch").whole()

    suspend fun unwatch() {
        company.read("browser.unwatch")
    }

    /** The newest screen that watches. One that closes later must not end its picture. */
    fun claim(): Any = Any().also { company.computer.kept["browser-watch"] = it }

    fun owns(claim: Any): Boolean = company.computer.kept["browser-watch"] === claim

    suspend fun takeOver(): BrowserSession = company.change("browser.takeover").field("session")

    suspend fun handBack(note: String): BrowserSession = company.change("browser.handback") {
        if (note.isNotBlank()) put("note", note.trim())
    }.field("session")

    suspend fun stop() {
        company.change("browser.stop")
    }

    /** Gives the address of the page when this led to another one. */
    suspend fun input(input: PageInput): String? =
        company.change("browser.input") { put("event", input.json()) }.whole<BrowserInputDone>().url
}

@kotlinx.serialization.Serializable
internal data class BrowserInputDone(val ok: Boolean = true, val url: String? = null)

/** One picture of the page. [width] and [height] are the page's own, which its places are given in. */
class BrowserFrame(val base64: String, val width: Int, val height: Int, val seq: Int)

object BrowserChanges {
    fun session(event: ServerEvent) = event.name == "browser.session_changed"

    fun frame(event: ServerEvent, company: String): BrowserFrame? {
        if (event.name != "browser.frame") return null
        fun value(name: String) = event.data[name] as? JsonPrimitive
        if (value("company_id")?.contentOrNull != company) return null
        return BrowserFrame(
            value("data_base64")?.contentOrNull ?: return null,
            value("width")?.intOrNull ?: 0, value("height")?.intOrNull ?: 0, value("seq")?.intOrNull ?: 0,
        )
    }
}
