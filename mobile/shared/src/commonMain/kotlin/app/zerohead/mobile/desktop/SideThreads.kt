package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.field
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.foldThreads
import app.zerohead.mobile.lib.hiddenThreads
import app.zerohead.mobile.lib.isListed
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.threadWord
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.chats.ArchiveAnyway
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.threadTone
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonObject

/** The middle of the face above, where the line down begins. */
private val TRUNK = 20.5.dp
private val BRANCH = 35.dp

/**
 * A bot's threads under it, as `ThreadLines.tsx`: one dotted line from its face down to the last one,
 * and a short branch to each in that thread's colour. The first three, and the rest behind **N more**.
 */
@Composable
internal fun SideThreads(here: Here, bot: BotRow) {
    val drafts = LocalDesk.current?.drafts
    val now = here.nowShowing()
    val threads = orderedThreads(bot.threads).filter { isListed(it, drafts?.holds(here.key("chat/${it.taskId}")) == true, now) }
    if (threads.isEmpty()) return
    var open by rememberSaveable(bot.agentId) { mutableStateOf(false) }
    val (shown, hideable) = foldThreads(threads, open, now)
    Column(Modifier.fillMaxWidth().padding(bottom = 3.dp)) {
        for (thread in shown) androidx.compose.runtime.key(thread.taskId) {
            ThreadRow(here, bot, thread, thread.taskId == now, last = thread == shown.last() && hideable.isEmpty())
        }
        if (hideable.isNotEmpty()) {
            val hidden = if (open) "" else hiddenThreads(hideable)
            val more = if (open) "Show less" else "${hideable.size} more"
            Row(
                Modifier.fillMaxWidth().wires(Tone.NONE, last = true).padding(start = BRANCH).press { open = !open }
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOf("$more, threads of ${bot.name}", hidden).filter { it.isNotEmpty() }.joinToString(", ")
                        stateDescription = if (open) "Open" else "Closed"
                    }.heightIn(min = 26.dp).padding(horizontal = 7.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                Icon(if (open) Lucide.ChevronDown else Lucide.ChevronRight, size = 13.dp, color = Zh.colors.textMuted)
                Text(more, Modifier.weight(1f), Zh.type.small, Zh.colors.textSecondary, maxLines = 1)
                if (hidden.isNotEmpty()) Text(hidden, style = Zh.type.small, color = Zh.colors.textMuted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ThreadRow(here: Here, bot: BotRow, thread: BotThread, on: Boolean, last: Boolean) {
    val colors = Zh.colors
    val work = rememberWork()
    var asking by rememberSaveable { mutableStateOf("") }
    var going by remember { mutableStateOf<JsonObject?>(null) }
    val word = threadWord(thread)
    val tone = threadTone(thread.state)
    val open = { here.sections.start(Section.TEAM, ChatRoute(thread.taskId, bot.name)) }
    /** Its chat may be open, and then there is nothing to read in it any more. */
    fun gone() {
        here.all.bots.refresh()
        val main = bot.taskId
        if (on && main != null) here.sections.start(Section.TEAM, ChatRoute(main, bot.name))
    }
    val acts = listOfNotNull(
        Act("Open", run = open),
        Act("Stop ${bot.name} here", Lucide.Square) { asking = "stop" }.takeIf { thread.state == "working" || thread.state == "waiting" },
        Act("Archive thread", Lucide.Archive, enabled = !work.busy) {
            work.run {
                val result = here.api.chats.archive(thread.taskId)
                if (result.field<Boolean>("archived")) gone()
                else {
                    going = result.field("open")
                    asking = "archive"
                }
            }
        }.takeIf { bot.closed == null },
    )
    WithActs("More for ${thread.title}", acts) {
        Row(
            Modifier.fillMaxWidth().wires(tone, last).padding(start = BRANCH).clip(ControlShape).background(if (on) colors.current else Color.Transparent)
                .pointerHoverIcon(PointerIcon.Hand).selectable(on, role = Role.Tab, onClick = open)
                .semantics(mergeDescendants = true) { contentDescription = "${thread.title}, thread with ${bot.name}, $word" }
                .heightIn(min = 26.dp).padding(start = 7.dp, end = 10.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Text(thread.title, Modifier.weight(1f), Zh.type.small.copy(fontWeight = FontWeight(if (on) 600 else 400)), colors.text, maxLines = 1)
            val loud = tone == Tone.YOU || word == "Done, new"
            Text(word, style = Zh.type.small.copy(fontWeight = FontWeight(if (loud) 650 else 400)), color = if (loud) colors.textSecondary else colors.textMuted, maxLines = 1)
        }
    }
    Trouble(work.error, Modifier.padding(start = BRANCH))
    when (asking) {
        "stop" -> ConfirmSheet("Stop ${bot.name} in “${thread.title}”?", "What it wrote and did so far stays.", "Stop", { asking = "" }, calm = true) {
            here.api.chats.stop(thread.taskId)
            here.all.bots.refresh()
            asking = ""
        }
        "archive" -> ArchiveAnyway(here, thread.taskId, going, { asking = "" }) { gone() }
    }
}

/** The line down from the face, to the middle of the [last] row, and the branch to this one. */
@Composable
private fun Modifier.wires(tone: Tone, last: Boolean): Modifier {
    val colors = Zh.colors
    val still = colors.textMuted
    val ink = when (tone) {
        Tone.YOU -> colors.light
        Tone.ALIVE -> colors.water
        Tone.DONE -> colors.done
        Tone.NONE -> still
    }
    return drawBehind {
        val thick = 1.8.dp.toPx()
        val dots = PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx()))
        val x = TRUNK.toPx()
        val middle = size.height / 2
        drawLine(still, Offset(x, 0f), Offset(x, if (last) middle else size.height), thick, StrokeCap.Round, dots)
        drawLine(ink, Offset(x + 4.dp.toPx(), middle), Offset((BRANCH - 2.dp).toPx(), middle), thick, StrokeCap.Round, dots)
    }
}
