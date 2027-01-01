package app.zerohead.mobile.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.RunIs
import app.zerohead.mobile.lib.STEP_WORDS
import app.zerohead.mobile.lib.agentId
import app.zerohead.mobile.lib.runIs
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.bold
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.tasks.RunLiveWords
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/* The pieces of Today that the path (`HomeScreen.kt`) is made of. */

/** What it is, why, all of it when it is the [first] one, and under them its button and another way (`.slip`). */
@Composable
internal fun Slip(say: AnnotatedString, meta: AnnotatedString, first: Boolean, action: String, more: (@Composable () -> Unit)?, preview: String = "", onClick: () -> Unit) =
    SlipWords(say, meta) {
        if (first && preview.isNotEmpty()) Box(Modifier.fillMaxWidth().background(Zh.colors.page, InputShape).heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            MarkdownText(preview)
        }
        if (first) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            MainButton(action, if (Zh.desk) Modifier else Modifier.weight(1f), onClick = onClick)
            more?.invoke()
        } else Actions {
            OutlineButton(action, onClick = onClick)
            more?.invoke()
        }
    }

@Composable
internal fun SlipWords(say: AnnotatedString, meta: AnnotatedString, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(say, style = Zh.type.slip)
        Text(meta, Modifier.padding(top = 4.dp), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp), Zh.colors.textSecondary)
    }
    content()
}

@Composable
internal fun RunningRow(here: Here, run: Run) {
    val all = here.all
    val task = all.task(run.taskId)
    // The computer says of a bot's newest run what kind of step it is at.
    val doing = all.bots.value?.bots?.firstOrNull { it.agentId == run.agentId }?.doing?.takeIf { it.runId == run.id }
    RunRow(
        here, run, Ring.WORKING, null,
        rich {
            bold(all.nameOf(run.agentId))
            append(
                when (runIs(run, task)) {
                    RunIs.TALK -> " is answering"
                    RunIs.SUMMARY -> " is summing up older messages"
                    RunIs.WORK -> " is working" + task?.let { " on ${it.title}" }.orEmpty()
                },
            )
        },
        RunLiveWords(here, run, STEP_WORDS[doing?.step] ?: "Working"), false, shortDuration(run.startedAt ?: run.createdAt, all.now),
    )
}

/** A run as a line that opens its work: who and what, under it the step or the answer, and the time. */
@Composable
private fun RunRow(here: Here, run: Run, ring: Ring?, mood: Mood?, title: AnnotatedString, under: String, failed: Boolean, time: String) {
    val beside = Zh.desk || !largeLetters
    Row(
        Modifier.fillMaxWidth().press(shape = InputShape) { here.openWork(run.id, run.taskId) }.heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 9.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        AgentFace(run.agentId, here.all.nameOf(run.agentId), Modifier.padding(top = 1.dp), ring, mood, size = 38.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Zh.type.body.copy(lineHeight = 21.sp))
            if (!beside) Text(time, style = Zh.type.small, color = Zh.colors.textMuted)
            if (under.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (failed) Icon(Lucide.AlertTriangle, Modifier.padding(top = 2.dp), 14.dp, Zh.colors.textSecondary)
                    Text(under, style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 18.9.sp), color = Zh.colors.textSecondary, maxLines = 2)
                }
            }
        }
        if (beside) Text(time, Modifier.padding(top = 2.dp), Zh.type.small.copy(lineHeight = 20.sp), Zh.colors.textMuted)
    }
}

/** Once after an update. Putting it away is only for this phone, until the app is opened again. */
@Composable
internal fun WhatsNew(here: Here, status: UpdateStatus) {
    var open by rememberSaveable { mutableStateOf(false) }
    val gone = here.phone.newsPutAway
    if (gone == status.running) return
    val colors = Zh.colors
    Column(Modifier.padding(top = 18.dp).fillMaxWidth().clip(CardShape).background(colors.hover).border(1.dp, colors.line, CardShape)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Updated to ${status.running}", Modifier.weight(1f), Zh.type.body.copy(fontSize = 13.5.sp))
            PlainButton("What's new", Modifier.semantics { contentDescription = "What's new, ${if (open) "open" else "closed"}" }, icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
            IconButton(Lucide.X, "Dismiss what's new for ${status.running}") { here.phone.newsPutAway = status.running }
        }
        if (open) {
            Hairline()
            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (entry in status.installedNotes) {
                        Column {
                            Note(listOfNotNull(entry.version, entry.date).joinToString(" · "))
                            MarkdownText(entry.notes)
                        }
                    }
                }
            }
        }
    }
}
