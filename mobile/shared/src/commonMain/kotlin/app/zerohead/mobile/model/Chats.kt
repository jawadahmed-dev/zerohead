package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BotPreview(val kind: String, val text: String = "")

/** A bot's body and the colour of its fur, by the names the computer has for them. */
@Serializable
data class BotLook(val shape: String, val color: String)

@Serializable
data class BotTask(val id: String, val title: String, val kind: String)

/** `run`, `ask` or `waits`, which decides what else is there. */
@Serializable
data class BotDoing(
    @SerialName("is") val kind: String,
    @SerialName("run_id") val runId: String? = null,
    val purpose: String? = null,
    val task: BotTask? = null,
    /** Reading, searching, writing and so on: only the kind of step, never what is in it. */
    val step: String? = null,
    val asking: Boolean = false,
    val title: String? = null,
    val wait: BotWait? = null,
)

@Serializable
data class BotThread(
    @SerialName("task_id") val taskId: String,
    val title: String,
    val state: String,
    val unread: Long = 0,
    @SerialName("last_at") val lastAt: Long = 0,
)

@Serializable
data class BotRow(
    @SerialName("agent_id") val agentId: String,
    val name: String,
    val title: String = "",
    val state: String,
    @SerialName("task_id") val taskId: String? = null,
    /** What it does or waits for at this moment. */
    val doing: BotDoing? = null,
    /** From API level 79. */
    val look: BotLook? = null,
    val muted: Boolean = false,
    val pinned: Boolean = false,
    val lead: Boolean = false,
    /** Why it can only be read. */
    val closed: String? = null,
    val preview: BotPreview? = null,
    @SerialName("last_at") val lastAt: Long? = null,
    val unread: Long = 0,
    val threads: List<BotThread> = emptyList(),
)

@Serializable
data class BotList(val ready: Boolean, val bots: List<BotRow>)

@Serializable
data class BotWait(val why: String)

@Serializable
data class BotRun(val id: String, val status: String, val error: String? = null)

@Serializable
data class BotConversation(
    @SerialName("task_id") val taskId: String,
    @SerialName("agent_id") val agentId: String,
    val title: String = "",
    @SerialName("is_main") val isMain: Boolean = true,
    val generation: Long,
    @SerialName("last_seq") val lastSeq: Long = 0,
    @SerialName("last_read_seq") val lastReadSeq: Long = 0,
    val state: String,
    val wait: BotWait? = null,
    val closed: String? = null,
    /** The reply being written now. */
    val reply: BotRun? = null,
    val asks: List<InboxItem> = emptyList(),
    @SerialName("retry_seq") val retrySeq: Long? = null,
)

@Serializable
data class Attachment(val id: String, val title: String)

@Serializable
data class BotEntry(
    val seq: Long,
    val kind: String,
    val at: Long,
    val text: String? = null,
    val more: Boolean = false,
    val waiting: Boolean = false,
    val run: BotRun? = null,
    @SerialName("approval_id") val approvalId: String? = null,
    val attachments: List<Attachment> = emptyList(),
)

@Serializable
data class BotPage(
    val chat: BotConversation,
    val entries: List<BotEntry>,
    @SerialName("has_before") val hasBefore: Boolean = false,
)
