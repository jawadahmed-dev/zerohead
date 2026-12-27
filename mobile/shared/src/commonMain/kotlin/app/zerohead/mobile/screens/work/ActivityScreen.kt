package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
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
    Screen(here.onBack) {
        item {
            Text("Activity", style = Zh.type.field.copy(fontWeight = FontWeight(650)))
            Note("Audit feed of user actions, scheduler events and agent tool calls.", Modifier.padding(top = 4.dp, bottom = 16.dp))
        }
        activity.error?.let { error -> item { Failed(error, onRetry = activity::refresh) } }
        if (entries == null && activity.error == null) item { Loading("Loading activity…") }
        if (entries != null) {
            if (entries.isEmpty()) item {
                Empty("No activity yet", "Actions taken by you, zerohead and your agents will show up here in real time.", Lucide.Activity) {
                    MainButton("Go to tasks") { here.sections.open(Section.TASKS) }
                }
            } else item {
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
    val actor = when {
        entry.actor == "system" -> "System"
        entry.actor == "user" -> "You"
        entry.actor.startsWith("agent:") -> here.all.nameOf(entry.actor.removePrefix("agent:"))
        else -> entry.actor
    }
    val id = entry.entityId
    val short = id.take(8)
    val title = when (entry.entityType) {
        "task" -> here.all.task(id)?.let { "#${it.number} ${it.title}" } ?: "Task $short"
        "agent" -> here.all.nameOf(id).takeUnless { it == "An agent" } ?: "Agent $short"
        "run" -> "Run $short"
        "project" -> here.all.projects.value?.find { it.id == id }?.name ?: "Project $short"
        "memory" -> id
        else -> "${entry.entityType} $short"
    }
    val route = when (entry.entityType) {
        "task" -> TaskRoute(id)
        "agent" -> AgentRoute(id)
        "run" -> RunRoute(id)
        "project" -> ProjectsRoute
        "memory" -> if ('/' in id && entry.action != "memory.deleted") MemoryPageRoute(id) else MemoryChangesRoute()
        else -> null
    }
    val details = (entry.details as? JsonObject)?.filterValues { it != JsonNull && it != JsonPrimitive("") }?.entries?.joinToString(" · ") { (key, value) ->
        "$key: ${(value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: value}"
    }
    androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when { entry.actor == "system" -> Lucide.Terminal; entry.actor.startsWith("agent:") -> Lucide.Bot; else -> Lucide.User }, size = 14.dp)
                Text(actor)
            }
            Badge(entry.action)
            if (route == null) Note(title) else TextLink(title) { here.go(route) }
        }
        if (!details.isNullOrEmpty()) Text(details, style = Zh.type.code, color = Zh.colors.textMuted)
        Note(relativeTime(entry.createdAt, here.all.now))
    }
}
