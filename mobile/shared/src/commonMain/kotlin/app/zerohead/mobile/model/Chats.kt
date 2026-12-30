package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class BotPreview(val kind: String, val text: String = "")

/** A bot's body and the colour of its fur, by the names the computer has for them. */
@Serializable
data class BotLook(val shape: String, val color: String)

@Serializable
data class BotTask(val id: String, val title: String, val kind: String, val status: String = "", val number: Long = 0)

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
    @SerialName("title_source") val titleSource: String = "",
    val work: BotWork? = null,
    val brought: Boolean = false,
    @SerialName("by_bot") val byBot: Boolean = false,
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
    val adapter: String = "",
    val voice: BotVoice? = null,
    @SerialName("owner_per_hour") val ownerPerHour: Int = 60,
    @SerialName("threads_return") val threadsReturn: String = "ask",
    @SerialName("more_threads") val moreThreads: Int = 0,
    @SerialName("archived_threads") val archivedThreads: Int = 0,
)

@Serializable
data class BotList(val ready: Boolean, val bots: List<BotRow>)

@Serializable
data class BotWait(
    val why: String,
    val project: String? = null,
    /** The start whose runs are used up. */
    val root: WaitRoot? = null,
    @SerialName("per_hour") val perHour: Int? = null,
    val until: Long? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    val scope: String? = null,
    val adapter: String? = null,
)

@Serializable
data class WaitRoot(val id: String, val revision: Long = 0, val used: Int = 0)

@Serializable
data class BotRun(
    val id: String,
    val status: String,
    val purpose: String? = null,
    val adapter: String? = null,
    val error: String? = null,
    val model: String? = null,
    @SerialName("started_at") val startedAt: Long? = null,
    @SerialName("finished_at") val finishedAt: Long? = null,
    /** The time limit that ended it, in milliseconds. */
    @SerialName("ended_by_time") val endedByTime: Long? = null,
    /** No agent was started, and why. */
    val refusal: String? = null,
    /** It failed, and zerohead tried again with another model. */
    val retried: Boolean = false,
)

@Serializable
data class BotConversation(
    @SerialName("task_id") val taskId: String,
    @SerialName("agent_id") val agentId: String,
    val title: String = "",
    @SerialName("is_main") val isMain: Boolean = true,
    val generation: Long,
    @SerialName("last_seq") val lastSeq: Long = 0,
    @SerialName("last_read_seq") val lastReadSeq: Long = 0,
    val unread: Long = 0,
    val state: String,
    val wait: BotWait? = null,
    val closed: String? = null,
    /** The reply being written now. */
    val reply: BotRun? = null,
    val asks: List<InboxItem> = emptyList(),
    @SerialName("retry_seq") val retrySeq: Long? = null,
    @SerialName("main_task_id") val mainTaskId: String? = null,
    @SerialName("archived_at") val archivedAt: Long? = null,
    @SerialName("adapter_override") val adapterOverride: String? = null,
    @SerialName("answer_only") val answerOnly: Boolean = false,
    /** The final answer of this thread goes to the main chat without a press. */
    @SerialName("returns_by_itself") val returnsByItself: Boolean = false,
    val model: BotChatModel = BotChatModel(),
    val start: BotStart? = null,
    val work: BotWork? = null,
)

@Serializable
data class Attachment(
    val id: String,
    val title: String,
    val kind: String = "",
    val caption: String? = null,
    val url: String? = null,
    @SerialName("chat_id") val chatId: String? = null,
    @SerialName("message_id") val messageId: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    val bytes: Long? = null,
)

@Serializable
data class BotEntry(
    val seq: Long,
    val kind: String,
    val at: Long,
    val generation: Long? = null,
    val text: String? = null,
    val more: Boolean = false,
    val waiting: Boolean = false,
    val run: BotRun? = null,
    @SerialName("comment_id") val commentId: String? = null,
    @SerialName("approval_id") val approvalId: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val starred: Boolean = false,
    @SerialName("reply_to") val replyTo: BotQuote? = null,
    val source: BotSourceChat? = null,
    val card: UiBlock? = null,
    val work: List<BotWork> = emptyList(),
    val task: BotTask? = null,
    val handoff: BotAsk? = null,
    /** A task somebody gave the bot, on its card and on its result. */
    @SerialName("task_card") val taskCard: BotTaskCard? = null,
    @SerialName("as_work") val asWork: Boolean = false,
    val reactions: List<BotReaction> = emptyList(),
    @SerialName("from_agent_id") val fromAgentId: String? = null,
)

/** [ended] is `done`, `review`, `failed` or `stopped`, and null while the task goes on. */
@Serializable
data class BotTaskCard(
    val state: String, val ended: String? = null, val newest: Boolean = true,
    @SerialName("run_id") val runId: String? = null,
    val step: String? = null, val wait: BotWait? = null,
    @SerialName("waits_for_others") val waitsForOthers: Boolean = false,
    val asks: List<InboxItem> = emptyList(), val failed: BotRun? = null,
    @SerialName("from_agent_id") val fromAgentId: String? = null,
    @SerialName("part_of") val partOf: BotTask? = null,
    val parts: List<BotTaskPart> = emptyList(),
    @SerialName("parts_count") val partsCount: Int = 0,
    @SerialName("parts_done") val partsDone: Int = 0,
    @SerialName("parts_need") val partsNeed: Int = 0,
    @SerialName("given_away") val givenAway: Boolean = false,
    @SerialName("given_to") val givenTo: String? = null,
    val routine: BotTaskRoutine? = null,
    val earlier: List<BotEarlierResult> = emptyList(),
    @SerialName("earlier_count") val earlierCount: Int = 0,
    @SerialName("earlier_from") val earlierFrom: Long? = null,
    @SerialName("cost_e7") val cost: Long = 0, val unpriced: Boolean = false,
)

@Serializable
data class BotTaskPart(
    val task: BotTask, val state: String, val ended: String? = null,
    @SerialName("agent_id") val agentId: String? = null,
    @SerialName("run_id") val runId: String? = null,
    val step: String? = null, val ask: InboxItem? = null,
    val parts: List<BotTaskPart> = emptyList(),
    @SerialName("parts_count") val partsCount: Int = 0,
    @SerialName("parts_done") val partsDone: Int = 0,
)

@Serializable data class BotTaskRoutine(val id: String, val title: String)
@Serializable data class BotEarlierResult(val task: BotTask, val ended: String, val at: Long)

/** An emoji on a message, [by] the `owner` or the `bot`. */
@Serializable
data class BotReaction(val by: String, val emoji: String)

@Serializable
data class BotPage(
    val chat: BotConversation,
    val entries: List<BotEntry>,
    @SerialName("has_before") val hasBefore: Boolean = false,
    @SerialName("has_after") val hasAfter: Boolean = false,
)


@Serializable
data class BotVoice(val tone: String? = null, val length: String? = null, val words: String = "")

@Serializable
data class BotChatModel(
    val model: String? = null,
    val effort: String? = null,
    @SerialName("model_from") val modelFrom: String = "",
    @SerialName("effort_from") val effortFrom: String = "",
)

@Serializable
data class BotStart(
    val source: String,
    val text: String? = null,
    @SerialName("can_return") val canReturn: Boolean = false,
    @SerialName("source_task_id") val sourceTaskId: String? = null,
    @SerialName("up_to") val upTo: Long? = null,
    val summary: ChatSummary? = null,
)

@Serializable
data class ChatSummary(val id: Long, val state: String, val problem: String? = null)

@Serializable
data class BotQuote(val seq: Long, val kind: String, val text: String)

@Serializable
data class BotSourceChat(@SerialName("task_id") val taskId: String, val title: String)

/** A card of an old chat. It only shows what was saved. */
@Serializable
data class OldCard(
    val id: String,
    @SerialName("turn_id") val turnId: String,
    val kind: String,
    val status: String,
    val payload: JsonObject,
    val resolution: JsonObject? = null,
) {
    val block: UiBlock get() = UiBlock(id = id, kind = kind, status = status, payload = payload, resolution = resolution)
}

@Serializable
data class BotWork(
    val id: String? = null,
    @SerialName("agent_id") val agentId: String? = null,
    val task: BotTask? = null,
    val thread: BotSourceChat? = null,
    val state: String,
    val held: Boolean = false,
    val answer: String? = null,
    @SerialName("can_retry") val canRetry: Boolean = false,
    @SerialName("cost_e7") val cost: Long = 0,
    val unpriced: Boolean = false,
)

@Serializable
data class BotAsk(
    val id: String,
    val bot: String,
    val what: String,
    val state: String,
    val task: BotTask? = null,
    @SerialName("approval_id") val approvalId: String? = null,
    @SerialName("asked_by") val askedBy: String = "",
    /** What comes back: `result`, `advice` or `none`. */
    val reply: String = "result",
    val wait: BotWait? = null,
    val needs: AskNeed? = null,
    @SerialName("result_held") val resultHeld: Boolean = false,
    val step: String? = null,
    @SerialName("sent_at") val sentAt: Long = 0,
    @SerialName("ended_at") val endedAt: Long? = null,
    val failed: BotRun? = null,
    @SerialName("cost_e7") val cost: Long = 0,
    val unpriced: Boolean = false,
    val estimated: Boolean = false,
    @SerialName("stopped_by") val stoppedBy: String? = null,
    val late: Boolean = false,
    val reopened: Boolean = false,
)

/** What the owner is asked in the work of a bot that was asked. */
@Serializable
data class AskNeed(val kind: String, @SerialName("item_id") val itemId: String, val title: String = "", @SerialName("approval_id") val approvalId: String? = null)

/** One step on the way to a request. */
@Serializable
data class AskAbove(val by: AskFrom, val bot: String, val task: BotTask? = null, @SerialName("handoff_id") val handoffId: String? = null)

@Serializable
data class AskFrom(@SerialName("is") val kind: String, @SerialName("agent_id") val agentId: String? = null, val title: String? = null)

@Serializable
data class BotSearchHit(
    val bot: String,
    @SerialName("task_id") val taskId: String,
    val thread: String? = null,
    val seq: Long,
    val text: String,
    val kind: String = "",
)

@Serializable
data class BotSearchPage(val hits: List<BotSearchHit>, val next: String? = null)

@Serializable
data class BotResultItem(
    val kind: String,
    val at: Long,
    val title: String,
    @SerialName("task_id") val taskId: String,
    /** The name of the thread. Null for the main chat. */
    val thread: String? = null,
    val seq: Long? = null,
    val attachment: Attachment? = null,
    val task: BotTask? = null,
)

@Serializable
data class BotResultsPage(val items: List<BotResultItem>, val next: String? = null)

@Serializable
data class BotLivePart(val text: String, val seq: Long, val more: Boolean)

@Serializable
data class OldChat(
    val id: String,
    val title: String,
    @SerialName("company_id") val companyId: String? = null,
    @SerialName("company_name") val companyName: String? = null,
    @SerialName("archived_at") val archivedAt: Long? = null,
    @SerialName("last_message_at") val lastMessageAt: Long,
    @SerialName("last_preview") val lastPreview: String? = null,
)

@Serializable
data class OldMessage(
    val id: String,
    val role: String,
    val content: String,
    val status: String,
    val error: String? = null,
    val model: String? = null,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class OldChatPage(val chat: OldChat, val messages: List<OldMessage>, @SerialName("has_more") val hasMore: Boolean)


@Serializable
data class ChatSlash(
    val name: String,
    @SerialName("qualified_name") val qualifiedName: String,
    @SerialName("requires_qualification") val requiresQualification: Boolean = false,
    val kind: String,
    val label: String,
    val description: String = "",
    val picker: String? = null,
    @SerialName("runs_without_args") val runsWithoutArgs: Boolean = false,
) {
    val command get() = if (requiresQualification) qualifiedName else name
}

@Serializable
data class HandoffView(
    val handoff: BotAsk,
    val brief: String,
    @SerialName("done_when") val doneWhen: String? = null,
    val files: List<Attachment> = emptyList(),
    val result: String? = null,
    val runs: List<BotRun> = emptyList(),
    val asked: List<BotAsk> = emptyList(),
    val above: List<AskAbove> = emptyList(),
)

@Serializable
data class ChatRoutine(
    val id: String, val title: String, val paused: Boolean,
    @SerialName("agent_id") val agentId: String,
    @SerialName("next_due_at") val nextDueAt: Long? = null,
)

@Serializable
data class ChatRunLog(val event: JsonObject)

@Serializable
data class ChatModelCatalog(val harness: String, val models: List<ChatModelOption>)

@Serializable
data class ChatModelOption(
    val id: String,
    val label: String,
    @SerialName("resolved_id") val resolved: String? = null,
    @SerialName("effort_levels") val efforts: List<String> = emptyList(),
    @SerialName("is_default") val default: Boolean = false,
)
