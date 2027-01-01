package app.zerohead.mobile.screens.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.rememberRunLog
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.lib.botLine
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.describeRun
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.Tabs
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.screens.approvals.needs
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.tasks.StopTask
import app.zerohead.mobile.screens.tasks.Stopping
import app.zerohead.mobile.screens.tasks.storyContext
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh

/** The newest things a bot did, in sight under its page. */
private const val STEPS = 3
private val Around = 14.dp

/**
 * The browser on a phone that is held upright: the page in a frame, who uses it and for what, what can
 * be done and the way to write to it. Once it is the owner's, the page has all the room there is.
 */
@Composable
internal fun PhoneBrowser(
    here: Here, bot: String?, session: BrowserSession, work: Work, trouble: String?, send: (PageInput) -> Unit,
    onTake: () -> Unit, onReturn: () -> Unit, onStop: () -> Unit,
) {
    val bots = here.all.bots.value?.bots.orEmpty()
    // The computer names who asked. Else it is the one whose step is the browser, or the one this was opened from.
    val who = bots.firstOrNull { it.agentId == session.agentId } ?: bots.filter { it.doing?.step == "browsing" }.singleOrNull() ?: bots.firstOrNull { it.name == bot }
    val name = who?.name ?: session.agentId?.let(here.all::nameOf) ?: bot
    val run = who?.doing?.runId?.let { id -> here.all.runs.value.orEmpty().firstOrNull { it.id == id && it.status == "running" } }
    val about = remember(here.api) { StageAbout() }
    var ending by remember { mutableStateOf<Run?>(null) }
    val shape = corner(20.dp)
    val frame = Modifier.clip(shape).background(if (session.mine) Zh.colors.side else Zh.colors.raised).then(if (Zh.look.printed) Modifier.border(1.dp, Zh.colors.fieldLine, shape) else Modifier)
    // The same picture goes on when the owner takes over. Only its frame is another one then.
    val using by rememberUpdatedState(send)
    val stage = remember(here.api) { movableContentOf { now: BrowserSession, modifier: Modifier -> BrowserStage(here, now, modifier, { using(it) }, flat = false, about = about) } }
    Column(Modifier.fillMaxSize()) {
        Head(here, session, name, who, work, onReturn, onStop)
        if (session.mine) {
            OpenTabs(session, send)
            AddressRow(session.url.orEmpty(), send)
            trouble?.let { Alert(it, Modifier.padding(horizontal = Around, vertical = 6.dp)) }
            stage(session, Modifier.weight(1f).fillMaxWidth().padding(horizontal = Around).then(frame))
            TypeRow(send, flat = false)
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Around).padding(top = 6.dp)) {
                Column(frame) {
                    session.url?.takeIf(String::isNotBlank)?.let { url ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                            Icon(Lucide.Globe, size = 14.dp, color = Zh.colors.textMuted)
                            Text(url.removePrefix("https://").trimEnd('/'), Modifier.weight(1f, fill = false), Zh.type.small, Zh.colors.textSecondary, maxLines = 1)
                        }
                    }
                    // As high as its page, but what stands under it stays in sight.
                    val page = about.page
                    val ratio = if (page == null || page.height <= 0f) 16 / 9f else (page.width / page.height).coerceIn(0.85f, 2.2f)
                    stage(session, Modifier.fillMaxWidth().aspectRatio(ratio))
                }
                val others = session.tabs.filterNot { it.active }.map { tab -> tab.title.trim().ifEmpty { tab.url } }
                if (others.isNotEmpty()) Note("Also open: ${others.joinToString(", ")}", Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp))
                trouble?.let { Alert(it, Modifier.padding(top = 10.dp)) }
                if (session.asked) Asks(session, name)
                else Doing(here, session, who, run)
                if (about.words.isNotEmpty()) Note(about.words, Modifier.padding(start = 6.dp, top = 12.dp, bottom = 12.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Around, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                if (session.active || session.asked) MainButton(if (work.busy) "Taking over…" else "Take over", Modifier.weight(1f), enabled = !work.busy, onClick = onTake)
                if (run != null && name != null) OutlineButton("Stop $name", Modifier.weight(1f)) { ending = run }
                else OutlineButton("Stop browser", Modifier.weight(1f), onClick = onStop)
            }
            if (who?.taskId != null && who.closed == null) WriteTo(here, who, who.taskId)
            else Box(Modifier.navigationBarsPadding())
        }
    }
    ending?.let { StopTask(here, null, Stopping(it.id, it.agentId), emptyList(), false, { ending = null }) { here.all.runs.refresh() } }
}

@Composable
private fun Head(here: Here, session: BrowserSession, name: String?, who: BotRow?, work: Work, onReturn: () -> Unit, onStop: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
) {
    var menu by remember { mutableStateOf(false) }
    val align = if (session.mine) TextAlign.Start else TextAlign.Center
    IconButton(Lucide.ArrowLeft, "Back", color = Zh.colors.textSecondary, size = 20.dp, onClick = here::back)
    Column(Modifier.weight(1f), horizontalAlignment = if (session.mine) Alignment.Start else Alignment.CenterHorizontally) {
        Text(name?.let { "$it’s browser" } ?: "The browser", Modifier.semantics { heading() }, Zh.type.cardTitle, align = align, maxLines = 2)
        Note(if (session.mine) "You have control" else "On ${here.phone.stage.computer.name}", color = Zh.colors.textSecondary, align = align)
    }
    if (session.mine) OutlineButton("Hand back", enabled = !work.busy, onClick = onReturn)
    Box {
        IconButton(Lucide.Ellipsis, "More for the browser") { menu = true }
        if (menu) Menu("More for the browser", { menu = false }) {
            if (who?.taskId != null) MenuItem("Open the chat with ${who.name}", { menu = false; toChat(here, who, who.taskId, focus = false) }, Lucide.MessageSquare)
            MenuItem("Stop browser", { menu = false; onStop() }, Lucide.Square, note = "Closes its tabs")
        }
    }
}

@Composable
private fun OpenTabs(session: BrowserSession, send: (PageInput) -> Unit) {
    if (session.tabs.size > 1) Tabs(
        session.tabs.mapIndexed { index, tab ->
            val name = tab.title.trim().ifEmpty { tab.url }.ifEmpty { "Tab ${index + 1}" }
            Option(tab.id, if (name.length > 28) name.take(27) + "…" else name) to null
        },
        session.tabs.firstOrNull { it.active }?.id.orEmpty(),
        { id ->
            // The page of the other tab opens in this one.
            val tab = session.tabs.first { it.id == id }
            if (!tab.active && Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(tab.url)) send(PageInput.Go(tab.url))
        },
        Modifier.padding(horizontal = 6.dp),
    )
}

/** The bot waits for the owner: what it says it needs. Take over stands under it. */
@Composable
private fun Asks(session: BrowserSession, name: String?) = Row(Modifier.padding(top = 16.dp).needs().padding(16.dp), Arrangement.spacedBy(14.dp)) {
    AgentFace(session.agentId, name ?: "An agent", mood = Mood.NEEDS, size = 42.dp)
    Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
        Text("${name ?: "An agent"} asks you to take over", style = Zh.type.slip)
        session.reason?.takeIf(String::isNotBlank)?.let { Text(it) }
        Note("It waits until you take over and hand the browser back.", color = Zh.colors.textSecondary)
    }
}

/** What it does in there and since when, and the last things it did. Only what the computer says. */
@Composable
private fun Doing(here: Here, session: BrowserSession, who: BotRow?, run: Run?) = Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 18.dp)) {
    val now = here.all.now
    val busy = who != null && (run != null || who.doing?.step == "browsing")
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (who != null) Box(Modifier.padding(4.dp)) { AgentFace(who.agentId, who.name, mood = botMood(who), size = 44.dp) }
        Column(Modifier.weight(1f)) {
            Text(if (who != null && busy) botLine(who, now) else "The browser is open", style = Zh.type.slip, maxLines = 3)
            if (run != null) Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val since = shortDuration(run.startedAt ?: run.createdAt, now)
                Dot(Tone.ALIVE)
                Note(listOfNotNull(if (since.first().isDigit()) "Working for $since" else since, run.costE7?.let(::money)).joinToString(", "), color = Zh.colors.textSecondary)
            } else tabWords(session)?.let { Note(it, color = Zh.colors.textSecondary) }
        }
    }
    if (run != null) Steps(here, run)
}

@Composable
private fun Steps(here: Here, run: Run) {
    val log = rememberRunLog(here, run.id).value
    val context = storyContext(here, run)
    val steps = remember(log, context) {
        if (log.isNullOrEmpty()) emptyList() else describeRun(log, context, live = true).let { story ->
            (story.before + story.passages.flatMap { it.work }).flatMap { it.steps } + listOfNotNull(story.pending)
        }.distinctBy { it.seq }.sortedByDescending { it.seq }.take(STEPS)
    }
    if (steps.isNotEmpty()) Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(7.dp)) {
        for (step in steps) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Text(clockTime(step.at, here.all.now), Modifier.widthIn(min = 40.dp), Zh.type.small.copy(lineHeight = 20.sp), Zh.colors.textMuted, maxLines = 1)
            Text(step.text, Modifier.weight(1f), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp), Zh.colors.textSecondary, maxLines = 2)
        }
    }
}

/** It looks like the box of its chat, and opens it with the keyboard. */
@Composable
private fun WriteTo(here: Here, who: BotRow, task: String) {
    val shape = corner(27.dp)
    Row(
        Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp).fillMaxWidth().background(Zh.colors.raised, shape).border(1.dp, Zh.colors.fieldLine, shape)
            .press(shape = shape) { toChat(here, who, task, focus = true) }.semantics { contentDescription = "Write to ${who.name}" }.heightIn(min = 52.dp).padding(start = 14.dp, end = 16.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        AgentFace(who.agentId, who.name, mood = Mood.IDLE, size = 26.dp)
        Text("Write to ${who.name}", Modifier.weight(1f), Zh.type.field, Zh.colors.textMuted, maxLines = 1)
    }
}

/** The chat is often where this was opened from, and then it is the way back. */
private fun toChat(here: Here, who: BotRow, task: String, focus: Boolean) {
    val before = here.nav.previousBackStackEntry?.takeIf { it.destination.hasRoute<ChatRoute>() }?.toRoute<ChatRoute>()
    val route = ChatRoute(task, who.name, focus = focus)
    when {
        before?.task == task && !focus -> here.back()
        before?.task == task -> here.nav.navigate(route) { popUpTo<ChatRoute> { inclusive = true } }
        here.sections.now == Section.TEAM -> here.go(route)
        else -> here.sections.open(Section.TEAM, route)
    }
}
