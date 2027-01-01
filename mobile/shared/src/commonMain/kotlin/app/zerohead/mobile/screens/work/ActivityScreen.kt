package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Near
import app.zerohead.mobile.desktop.shyly
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.activityActor
import app.zerohead.mobile.lib.activityWords
import app.zerohead.mobile.lib.chatDay
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.lib.utcWords
import app.zerohead.mobile.model.ActivityEntry
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.memory.MemoryChangesRoute
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.*

@Composable
fun ActivityScreen(here: Here) {
    var limit by rememberSaveable(here.company.id) { mutableStateOf(50) }
    val activity = rememberLive(here.computer, here.key("activity/$limit"), ProjectChanges::activity) {
        here.api.projects.activity(limit)
    }
    var previous by remember(here.api) { mutableStateOf<List<ActivityEntry>?>(null) }
    val answer = activity.value
    LaunchedEffect(answer) { if (answer != null) previous = answer }
    val entries = answer ?: previous
    val loadingMore = answer == null && previous != null && activity.error == null
    val desk = Zh.desk
    Screen(here.onBack, wide = if (desk) Wide.LIST else Wide.WORDS) {
        item {
            if (desk) TitleLine("Activity", AnnotatedString("What you, your agents and zerohead did, newest first.")) else {
                Text("Activity", style = Zh.type.field.copy(fontWeight = FontWeight(650)))
                Note("What you, your agents and zerohead did, newest first.", Modifier.padding(top = 4.dp, bottom = 16.dp))
            }
        }
        activity.error?.let { error -> item { Failed(error, onRetry = activity::refresh) } }
        if (entries == null && activity.error == null) item { Loading("Loading activity…") }
        if (entries != null) {
            if (entries.isEmpty()) item {
                Empty("No activity yet", "Actions taken by you, zerohead and your agents will show up here in real time.", Lucide.Activity) {
                    MainButton("Go to tasks") { here.sections.open(Section.TASKS) }
                }
            } else if (desk) for ((day, some) in entries.groupBy { chatDay(it.createdAt, here.all.now) }) {
                item("day/$day") { QuietHead("$day, ${some.size}", Modifier.padding(top = 24.dp, bottom = 6.dp)) }
                items(some, key = { it.id }) { ActivityEntryRow(here, it) }
            }
            else item {
                Card(pad = 0.dp) {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Hairline()
                        ActivityEntryRow(here, entry)
                    }
                }
            }
            if (loadingMore || answer != null && answer.size >= limit && limit < 500) item {
                OutlineButton(if (loadingMore) "Loading more…" else "Load more", Modifier.padding(top = 16.dp), enabled = !loadingMore) {
                    limit = (limit + 100).coerceAtMost(500)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityEntryRow(here: Here, entry: ActivityEntry) {
    val who = activityActor(entry)
    val actor = when {
        who == "system" -> "zerohead"
        who == "user" -> "You"
        who.startsWith("agent:") -> here.all.nameOf(who.removePrefix("agent:"))
        else -> who
    }
    var open by rememberSaveable(entry.id) { mutableStateOf(false) }
    val id = entry.entityId
    val title = when (entry.entityType) {
        "task" -> here.all.task(id)?.let { "#${it.number} ${it.title}" } ?: "a chat or a deleted task"
        // What an agent did by itself is about nobody else.
        "agent" -> if (entry.actor == "agent:$id") null else here.all.nameOf(id).takeUnless { it == "An agent" } ?: "an agent"
        "run" -> "Open the run"
        "project" -> here.all.projects.value?.find { it.id == id }?.name ?: "a project"
        "memory" -> id
        else -> null
    }
    val route = when (entry.entityType) {
        "task" -> TaskRoute(id)
        "agent" -> AgentRoute(id)
        "run" -> RunRoute(id)
        "project" -> ProjectsRoute(id)
        "memory" -> if ('/' in id && entry.action != "memory.deleted") MemoryPageRoute(id) else MemoryChangesRoute()
        else -> null
    }
    val details = (entry.details as? JsonObject)?.filterValues { it != JsonNull && it != JsonPrimitive("") }?.entries?.joinToString(" · ") { (key, value) ->
        "$key: ${(value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: value}"
    }
    val more = listOfNotNull(entry.action, "${entry.entityType} $id", details?.ifEmpty { null }).joinToString(" · ")
    val sign = when { who == "system" -> Lucide.Terminal; who.startsWith("agent:") -> Lucide.Bot; else -> Lucide.User }
    if (Zh.desk) return Near {
        Row(Modifier.heightIn(min = 46.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.width(40.dp), Alignment.Center) {
                if (who.startsWith("agent:")) AgentFace(who.removePrefix("agent:"), actor, mood = Mood.IDLE, size = 30.dp) else Icon(sign, size = 18.dp, color = Zh.colors.textSecondary)
            }
            FlowRow(Modifier.weight(1f), Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(actor, style = Zh.type.strong)
                Text(activityWords(entry), color = Zh.colors.textSecondary)
                if (title != null && route != null) TextLink(title, style = Zh.type.body) { here.go(route) }
            }
            PlainButton("Details", Modifier.shyly(open), icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
            // The exact moment belongs to it, because "yesterday" says little.
            Column(horizontalAlignment = Alignment.End) {
                Note(clockTime(entry.createdAt, entry.createdAt))
                if (open) Note(utcWords(entry.createdAt))
            }
        }
        if (open) Selectable { Text(more, Modifier.padding(start = 52.dp, bottom = 10.dp), Zh.type.code, Zh.colors.textMuted) }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(sign, size = 14.dp)
                Text(actor)
            }
            Text(activityWords(entry), color = Zh.colors.textSecondary)
            if (title != null && route != null) TextLink(title) { here.go(route) }
        }
        Note(relativeTime(entry.createdAt, here.all.now))
        PlainButton("Details", icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
        if (open) Text(more, style = Zh.type.code, color = Zh.colors.textMuted)
    }
}
