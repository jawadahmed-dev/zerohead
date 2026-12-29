package app.zerohead.mobile.screens.search

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.data.*
import app.zerohead.mobile.model.OperatorBlock
import app.zerohead.mobile.model.OperatorTurnId
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.ServerEvent
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shared.PlanAnswer
import app.zerohead.mobile.shared.PlanCard
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

internal const val OPERATOR_UNAVAILABLE = "Connect an operator model in Settings → Apps and tools to ask questions or plan changes"

private data class Turn(
    val prompt: String,
    val id: OperatorTurnId? = null,
    val text: String = "",
    val blocks: List<OperatorBlock> = emptyList(),
    val status: String = "streaming",
    val error: String? = null,
)

@Composable
internal fun OperatorScreen(here: Here, initial: String, submit: Boolean = false) {
    val api = here.api.search
    val config = rememberLive(here.computer, "operator/config", SearchChanges::operator) { api.operator() }
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf(initial) }
    var turns by remember { mutableStateOf(listOf<Turn>()) }
    var session by remember { mutableStateOf<String?>(null) }
    val early = remember { mutableListOf<ServerEvent>() }
    var error by remember { mutableStateOf<String?>(null) }
    var lost by remember { mutableStateOf(false) }
    var initialSent by rememberSaveable { mutableStateOf(false) }
    var stopPending by remember { mutableStateOf(false) }
    val sending = rememberWork()
    val stopping = rememberWork()
    val promoting = rememberWork()
    val ready = config.value?.configured == true
    val streaming = turns.lastOrNull()?.takeIf { it.status == "streaming" }
    val online = connection is ConnectionState.Connected
    val canSend = ready && online && streaming == null && (lost || turns.size < 6) && !sending.busy && !promoting.busy

    fun dispatch(event: ServerEvent, id: OperatorTurnId) {
        if (event.id("session_id") != id.session || event.id("turn_id") != id.turn) return
        val turn = turns.lastOrNull()?.takeIf { it.id == id && it.status == "streaming" } ?: return
        val update = when (event.name) {
            "operator.delta" -> turn.copy(text = (turn.text + event.id("text").orEmpty()).take(150_000))
            "operator.completed" -> turn.copy(
                text = event.id("text").orEmpty(),
                blocks = runCatching { event.data.field<List<OperatorBlock>>("blocks") }.getOrDefault(emptyList()),
                status = "completed",
            )
            "operator.failed" -> {
                val message = event.id("message").orEmpty()
                if (message.equals("Cancelled.", true)) turn.copy(status = "stopped")
                else turn.copy(status = "failed", error = message.ifBlank { "The operator could not answer." })
            }
            else -> return
        }
        turns = turns.dropLast(1) + update
        if (update.status != "streaming") stopPending = false
    }

    LaunchedEffect(here.computer, here.company.id) {
        here.computer.rpc.events.collect { event ->
            if (!SearchChanges.operator(event) || event.id("company_id") != here.company.id) return@collect
            val pending = turns.lastOrNull()?.takeIf { it.status == "streaming" } ?: return@collect
            val id = pending.id
            if (id != null) dispatch(event, id)
            else if (early.size < 512) early.add(event)
        }
    }
    LaunchedEffect(online) {
        if (!online && (session != null || turns.isNotEmpty())) {
            lost = true
            stopPending = false
            session = null
            early.clear()
            turns = turns.map { if (it.status == "streaming") it.copy(status = "failed") else it }
        }
    }

    fun ask() {
        val prompt = draft.trim()
        if (!canSend || prompt.isEmpty()) return
        sending.run {
            error = null
            stopPending = false
            if (lost) turns = emptyList()
            lost = false
            early.clear()
            draft = ""
            turns = turns + Turn(prompt)
            try {
                val id = api.ask(prompt, session)
                val running = turns.lastOrNull()?.takeIf { it.status == "streaming" } ?: return@run
                session = id.session
                turns = turns.dropLast(1) + running.copy(id = id)
                early.forEach { dispatch(it, id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                turns = turns.dropLast(1) + Turn(prompt, status = "failed", error = problem.words())
                if ((problem.message.orEmpty()).contains("session", true)) {
                    session = null
                    lost = true
                }
            } finally {
                early.clear()
            }
        }
    }

    LaunchedEffect(submit, canSend) {
        if (submit && canSend && !initialSent) {
            initialSent = true
            ask()
        }
    }
    LaunchedEffect(streaming?.id, stopPending, online) {
        val id = streaming?.id
        if (stopPending && id != null && online) {
            stopPending = false
            stopping.run { api.stop(id) }
        }
    }

    val close: () -> Unit = {
        val turn = streaming?.id
        if (turn != null && online) stopping.run {
            try { api.stop(turn) } finally { here.back() }
        } else if (!sending.busy) here.back()
    }
    Sheet(
        "Ask / Plan", close, error = error ?: sending.error ?: stopping.error ?: promoting.error,
        out = { PlainButton("Dismiss", enabled = !sending.busy && !stopping.busy, onClick = close) },
        main = {
            MainButton(if (turns.isEmpty()) "Ask" else "Send", enabled = canSend && draft.isNotBlank(), onClick = { ask() })
        },
    ) {
        Note("${here.company.name} · ${turns.size} / 6 turns")
        if (!config.settled) Loading("Checking the operator…")
        if (config.error != null) Failed("Could not check the operator.", onRetry = config::refresh)
        if (config.value != null && !ready) PlainButton(OPERATOR_UNAVAILABLE) { here.replace(SettingsRoute("tools")) }
        if (!online) Note("Offline. Reconnect to ask the operator.")
        if (lost) Note("The previous operator session and its unapplied plans expired.")
        if (turns.isEmpty() && ready) Note("Ask about paused agents, spend, tasks, or draft a reviewable multi-step plan. Every change waits for your confirmation.")
        turns.forEach { turn ->
            key(turn.prompt, turn.id) {
                Card {
                    Text(turn.prompt)
                    if (turn.text.isNotBlank()) Exact(turn.text)
                    turn.error?.let { Alert(it) }
                    if (turn.status == "stopped") Note("Stopped.")
                    turn.blocks.forEach { block ->
                        key(block.id) { OperatorCard(here, block, online && !lost && session == turn.id?.session && streaming == null && !promoting.busy) }
                    }
                }
            }
        }
        if (streaming != null) {
            Loading("Inspecting company…")
            OutlineButton(if (stopping.busy || stopPending) "Stopping…" else "Stop", enabled = !stopping.busy && !stopPending && online) {
                val id = streaming.id
                if (id == null) stopPending = true else stopping.run { api.stop(id) }
            }
        }
        if (turns.isNotEmpty() && streaming == null && !promoting.busy) PlainButton("Reset") {
            turns = emptyList()
            session = null
            draft = ""
            lost = false
            stopPending = false
            error = null
        }
        val active = session
        if (active != null && online && streaming == null && turns.any { it.status == "completed" }) {
            OutlineButton(if (promoting.busy) "Opening Chats…" else "Continue in Chats", enabled = !promoting.busy) {
                promoting.run {
                    val chat = api.promote(active)
                    here.back()
                    here.openChat(chat.taskId, here.all.nameOf(chat.agentId))
                }
            }
        }
        if (turns.size >= 6) Note("Reached the 6-turn limit. Reset to start a fresh question or continue in Chats.")
        Input(draft, { draft = it }, if (turns.isEmpty()) "Ask or plan with operator" else "Refine or ask a follow-up",
            placeholder = if (turns.isEmpty()) "Ask about your company or describe a plan…" else "Refine the plan or ask a follow-up…",
            enabled = canSend, onGo = { ask() })
    }
}

/** What the operator made: a plan waits for the owner here, and anything else is only read. */
@Composable
private fun OperatorCard(here: Here, block: OperatorBlock, valid: Boolean) {
    if (block.kind != "action_proposal") {
        UiBlocks(here, listOf(UiBlock(block.id, kind = block.kind, status = block.status, payload = block.payload, resolution = block.resolution)), old = true)
        return
    }
    PlanCard(
        here, block.id, block.payload, block.status, block.resolution, null, open = valid,
        apply = { steps, force ->
            val said = here.api.search.apply(block.id, steps.toSet(), force)
            PlanAnswer(if (said.drifted) said.drift ?: JsonObject(emptyMap()) else null, said.block.status, said.block.resolution)
        },
        dismiss = {},
        closedWords = "This plan is unavailable.",
    )
}
