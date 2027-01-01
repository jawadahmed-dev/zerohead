package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.PaneHead
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.proposalTitle
import app.zerohead.mobile.model.MemoryChange
import app.zerohead.mobile.model.MemoryChangePage
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.screens.library.Part
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
internal fun MemoryChangesScreen(here: Here, agent: String?) {
    val back = here.onBack
    if (Zh.desk) return Screen {
        item {
            PaneHead("Changes", back, "Memory", AnnotatedString("What was written in this memory, the newest first."))
            MemoryReadOnly(here, agent)
        }
        memoryHistory(here, agent, null)
    }
    Screen(here.onBack, "Memory") {
        item {
            Say("Changes")
            MemoryReadOnly(here, agent)
        }
        memoryHistory(here, agent, null)
    }
}

/** Changes of one page before "Show all". */
private const val HISTORY_SHOWN = 5

@Composable
internal fun MemoryHistory(here: Here, agent: String?, path: String?) {
    val api = here.api.memory(agent)
    val history = rememberLive(here.computer, here.key("memory/history/$agent/$path"), { MemoryChanges.pages(it, agent) }) { api.changes(path) }
    Loaded(history, "Loading changes…") { first ->
        var older by remember(first) { mutableStateOf<MemoryChangePage?>(null) }
        var rows by remember(first) { mutableStateOf(first.changes) }
        var selected by remember { mutableStateOf<MemoryChange?>(null) }
        val more = rememberWork()
        if (path != null && Zh.desk) Part("Earlier versions") else if (path != null) Label("Page history")
        if (rows.isEmpty()) Note("No changes yet.")
        if (Zh.desk) {
            var open by remember { mutableStateOf<String?>(null) }
            var all by remember { mutableStateOf(path == null) }
            var undoing by remember { mutableStateOf<MemoryChange?>(null) }
            (if (all) rows else rows.take(HISTORY_SHOWN)).forEach { change ->
                key(change.id) {
                    DeskChange(here, agent, change, path, open == change.id, { open = change.id.takeIf { _ -> it } }, ({ undoing = change }).takeIf { here.canWriteMemory(agent) })
                }
            }
            if (!all && rows.size > HISTORY_SHOWN) PlainButton("Show all ${rows.size}") { all = true }
            undoing?.let { change ->
                ConfirmSheet("Undo this change?", "This reverts “${change.message}” and writes the undo into the history as a change of its own.", "Undo", { undoing = null }, calm = true) {
                    api.undo(change.id)
                    history.refresh()
                    undoing = null
                }
            }
        } else rows.forEach { change ->
            ListRow(change.message, "${change.authorName} · ${agoWords(change.changedAt, here.all.now)}", { selected = change }, trailing = { Chevron() })
        }
        val next = if (older == null) first.older else older?.older
        if (next != null) PlainButton("Load older changes", enabled = !more.busy) {
            more.run {
                val nextPage = api.changes(path, next)
                rows = (rows + nextPage.changes).distinctBy { it.id }
                older = nextPage
            }
        }
        Trouble(more.error)
        selected?.let { change ->
            val diff = rememberLive(here.computer, here.key("memory/diff/$agent/${change.id}"), { false }) { api.diff(change.id) }
            var undo by remember { mutableStateOf(false) }
            Sheet(
                "Change diff", { selected = null },
                out = { PlainButton("Close") { selected = null } },
                main = {
                    if (here.canWriteMemory(agent) && diff.value != null) OutlineButton("Undo this change") { undo = true }
                },
            ) {
                Text(change.message)
                change.paths.forEach { Note("${it.action} · ${it.path}") }
                Loaded(diff, "Loading diff…") { Exact(it.ifBlank { "No text changes." }) }
            }
            if (undo && here.canWriteMemory(agent)) ConfirmSheet(
                "Undo this change?", "This writes a new change that reverses the one you reviewed.", "Undo", { undo = false }, calm = true,
            ) {
                api.undo(change.id)
                history.refresh()
                undo = false
                selected = null
            }
        }
    }
}

@Composable
internal fun MemoryProposalsScreen(here: Here, agent: String?) {
    val proposals = memoryProposals(here, agent)
    var selected by remember { mutableStateOf<MemoryProposal?>(null) }
    val back = here.onBack
    // The one that waits longest is open already. After an answer nothing opens by itself, so a second press answers nothing.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    if (Zh.desk) return Screen {
        item {
            PaneHead("Waiting for review", back, "Memory", AnnotatedString("Nobody reads these until you approve them."))
            MemoryReadOnly(here, agent)
        }
        live(proposals, "Loading proposals…") { list ->
            val sorted = list.sortedBy { it.createdAt }
            val open = if (chosen == null) sorted.firstOrNull() else sorted.firstOrNull { it.id == chosen }
            if (sorted.isEmpty()) item { Note("Nothing is waiting for your review.", Modifier.padding(top = 14.dp)) }
            items(sorted, key = { it.id }) { proposal ->
                val name = here.authorName(proposal.author)
                DeskRow(
                    AnnotatedString(proposalTitle(proposal)), { chosen = proposal.id }, Modifier.padding(top = 6.dp).wider(10.dp), note = "$name, ${agoWords(proposal.createdAt, here.all.now)}",
                    on = sorted.size > 1 && proposal == open, line = false, leading = { AgentFace(proposal.author.id.takeIf { it.startsWith("agent:") }?.removePrefix("agent:"), name, size = 30.dp) },
                )
                if (proposal == open) Review(here, agent, proposal, { chosen = ""; proposals.refresh() }) { body, buttons ->
                    Column(Modifier.padding(top = 8.dp, bottom = 20.dp), Arrangement.spacedBy(8.dp)) {
                        body()
                        buttons()
                    }
                }
            }
        }
    }
    Screen(here.onBack, "Memory") {
        item {
            Say("Waiting for review")
            MemoryReadOnly(here, agent)
        }
        live(proposals, "Loading proposals…") { list ->
            if (list.isEmpty()) item { Note("Nothing is waiting for your review.") }
            items(list.sortedBy { it.createdAt }, key = { it.id }) { proposal ->
                ListRow(proposal.path, here.authorName(proposal.author), { selected = proposal }, trailing = { Chevron() })
            }
        }
    }
    selected?.let { picked ->
        val proposal = proposals.value.orEmpty().firstOrNull { it.id == picked.id }
        if (proposal == null) {
            LaunchedEffect(picked.id) { selected = null }
        } else {
            Review(here, agent, proposal, { selected = null; proposals.refresh() }) { body, buttons ->
                Sheet("Review change", { selected = null }, busy = busy, error = error, out = { PlainButton("Close", enabled = !busy) { selected = null } }, main = { buttons() }) { body() }
            }
        }
    }
}

private class Reviewing(val busy: Boolean, val error: String?)

/**
 * One page that waits: what is there now, what would be there, and the answer. Approve waits until
 * both are on the screen.
 */
@Composable
private fun Review(here: Here, agent: String?, proposal: MemoryProposal, done: () -> Unit, place: @Composable Reviewing.(body: @Composable () -> Unit, buttons: @Composable () -> Unit) -> Unit) {
    val api = here.api.memory(agent)
    var reason by remember(proposal.id) { mutableStateOf("") }
    val work = rememberWork {
        if ((it as? ApiError)?.code == "conflict") "This page changed after the proposal was made. Reject it and let the agent propose again." else it.words()
    }
    val current = rememberLive(here.computer, here.key("memory/review/current/$agent/${proposal.path}"), { MemoryChanges.pages(it, agent) }) {
        try {
            listOf(api.page(proposal.path))
        } catch (error: ApiError) {
            if (error.code != "not_found") throw error
            emptyList()
        }
    }
    val writable = here.canWriteMemory(agent)
    val desk = Zh.desk
    Reviewing(work.busy, work.error).place({
        if (desk) Note("Kept as ${proposal.path}") else Text(proposal.path)
        if (!desk) Note(here.authorName(proposal.author))
        Loaded(current, "Loading current page…") { pages ->
            pages.firstOrNull()?.let { Label("Current page"); Exact(it.content) }
        }
        Label("Proposed page")
        Exact(proposal.content)
        if (writable) Field("Reason for rejection (optional)") {
            Input(reason, { reason = it }, "Reason for rejection (optional)", enabled = !work.busy)
        }
        if (desk) Trouble(work.error)
    }) {
        if (writable) Actions {
            OutlineButton("Reject", enabled = !work.busy) { work.run { api.review(proposal.id, false, reason); done() } }
            MainButton("Approve", enabled = !work.busy && current.value != null && current.error == null) { work.run { api.review(proposal.id, true); done() } }
        }
    }
}
