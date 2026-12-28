package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The browser of a company's bots, as it is now. */
@Serializable
data class BrowserSession(
    @SerialName("company_id") val companyId: String,
    val active: Boolean,
    val tabs: List<BrowserTab> = emptyList(),
    val url: String? = null,
    @SerialName("watcher_count") val watchers: Int = 0,
    /** `none`, `requested` or `active`. */
    @SerialName("takeover_state") val takeover: String,
    @SerialName("takeover_reason") val reason: String? = null,
    @SerialName("takeover_agent_id") val agentId: String? = null,
    @SerialName("takeover_task_id") val taskId: String? = null,
    @SerialName("takeover_inbox_item_id") val inboxItemId: String? = null,
) {
    val asked: Boolean get() = takeover == "requested"

    /** The owner has it, on this phone or another device. */
    val mine: Boolean get() = takeover == "active"
}

@Serializable
data class BrowserTab(@SerialName("tab_id") val id: String, val url: String, val title: String, val active: Boolean)

/** How the picture comes. */
@Serializable
data class BrowserWatch(val session: BrowserSession, val profile: String, @SerialName("target_fps") val fps: Int)
