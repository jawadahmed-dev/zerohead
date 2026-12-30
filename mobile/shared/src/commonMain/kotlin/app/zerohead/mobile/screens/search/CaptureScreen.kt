package app.zerohead.mobile.screens.search

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.mentionedPeople
import app.zerohead.mobile.model.CapturePerson
import app.zerohead.mobile.model.PersonCandidate
import app.zerohead.mobile.model.SavedCapture
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.delay

private sealed interface PersonChoice {
    data object Text : PersonChoice
    data class Linked(val person: PersonCandidate) : PersonChoice
    data class Create(val person: CapturePerson) : PersonChoice
}

@Composable
internal fun CaptureScreen(here: Here) {
    val api = here.api.search
    var body by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var handoff by rememberSaveable { mutableStateOf("") }
    var dictated by rememberSaveable { mutableStateOf(false) }
    var queued by remember { mutableStateOf(emptyList<String>()) }
    var choices by remember { mutableStateOf(emptyMap<String, PersonChoice>()) }
    var saved by remember { mutableStateOf<SavedCapture?>(null) }
    val work = rememberWork()
    val queries = remember(body) { mentionedPeople(body) }
    LaunchedEffect(queries) { delay(300); queued = queries }
    val key = remember(queued) { newKey() }
    val resolved = rememberLive(here.computer, here.key("capture/people/$key"), SearchChanges::people, ask = queued.isNotEmpty() && saved == null) {
        api.people(queued)
    }
    val matches = resolved.value.orEmpty().filter { it.query in queries && it.candidates.isNotEmpty() }
    val current = matches.associate { match ->
        match.query to (choices[match.query] ?: if (match.ambiguous) null else PersonChoice.Linked(match.candidates.first()))
    }
    val linked = current.values.filterIsInstance<PersonChoice.Linked>().mapTo(linkedSetOf()) { it.person.path }
    val new = current.values.filterIsInstance<PersonChoice.Create>().map { it.person }
    val pending = current.values.any { it == null } || queued != queries
    val active = here.all.agentList.filter { it.status == "active" && it.adapter !in setOf("http", "process") }
    val agent = active.firstOrNull { it.id == handoff }
    val mode = when {
        handoff == "personal" -> "personal_todo"
        // A message in its chat, which keeps the note as its source. A capture never makes a task (`plan/63` §3a).
        agent != null -> "assistant_thread"
        else -> null
    }
    Sheet(
        "Quick Capture", here::back, busy = work.busy, error = work.error,
        out = { PlainButton("Close", enabled = !work.busy, onClick = here::back) },
        main = {
            if (saved != null) MainButton("Done", onClick = here::back)
            else MainButton(if (work.busy) "Saving…" else "Save",
                enabled = !work.busy && body.isNotBlank() && new.size <= 32 && new.all { it.name.isNotBlank() }) {
                work.run { saved = api.capture(title, body, linked, new, pending, mode, agent?.id, dictated) }
            }
        },
    ) {
        val result = saved
        if (result != null) {
            Alert("Note saved", tone = AlertTone.SUCCESS)
            TextLink("Open note") { here.replace(MemoryPageRoute(result.path)) }
            result.taskId?.let { task ->
                if (mode == "assistant_thread" && agent != null) TextLink("Open chat") { here.back(); here.openChat(task, agent.name) }
                else TextLink("Open personal todo") { here.replace(TaskRoute(task)) }
            }
            result.handoffError?.let { Alert("Handoff failed. $it") }
        } else {
            Field("Note", action = { DictateButton(here, !work.busy) { words ->
                if (words.isNotBlank()) dictated = true
                body = listOf(body.trimEnd(), words.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
            } }) {
                Input(body, { body = it }, "Note", placeholder = "Write a note or record your thoughts…", rows = 4, enabled = !work.busy)
            }
            Input(title, { title = it.take(200) }, "Title", placeholder = "Title (optional)", enabled = !work.busy)
            if (resolved.error != null) Note("Couldn’t check names. You can still save this note.")
            matches.forEach { match ->
                val query = match.query
                val select: (PersonChoice) -> Unit = { choices = choices + (query to it) }
                when (val choice = current[query]) {
                    PersonChoice.Text -> Unit
                    is PersonChoice.Linked -> Actions {
                        PlainButton(choice.person.name, enabled = !work.busy) { here.replace(MemoryPageRoute(choice.person.path)) }
                        PlainButton("Remove ${choice.person.name}", enabled = !work.busy) { select(PersonChoice.Text) }
                    }
                    is PersonChoice.Create -> Card {
                        Label("New person")
                        Field("Name") { Input(choice.person.name, { select(PersonChoice.Create(choice.person.copy(name = it.take(120)))) }, "Name", enabled = !work.busy) }
                        Field("Email (optional)") { Input(choice.person.email.orEmpty(), { select(PersonChoice.Create(choice.person.copy(email = it.take(200)))) }, "Email (optional)", enabled = !work.busy) }
                        Field("Role (optional)") { Input(choice.person.role.orEmpty(), { select(PersonChoice.Create(choice.person.copy(role = it.take(200)))) }, "Role (optional)", enabled = !work.busy) }
                        PlainButton("Keep as text", enabled = !work.busy) { select(PersonChoice.Text) }
                    }
                    null -> {
                        Label("Who is $query?")
                        Actions {
                            match.candidates.forEach { person ->
                                OutlineButton(listOfNotNull(person.name, person.role, person.email).joinToString(" · "), enabled = !work.busy) {
                                    select(PersonChoice.Linked(person))
                                }
                            }
                            PlainButton("Keep as text", enabled = !work.busy) { select(PersonChoice.Text) }
                            OutlineButton("New person", enabled = !work.busy && new.size < 32) { select(PersonChoice.Create(CapturePerson(query.take(120)))) }
                        }
                    }
                }
            }
            PickRow("Hand off to", listOf(Option("", "None · save note only"), Option("personal", "Personal todo (for me)")) +
                active.map { Option(it.id, "The chat with ${it.name}") },
                handoff.takeIf { it == "personal" || agent != null }.orEmpty(), { handoff = it }, enabled = !work.busy,
                hint = if (handoff == "personal") "Only you see the todo. The note stays in company memory." else agent?.let { "${it.name} reads it as your message and answers there." })
            Note(if (pending) "You can confirm names later." else "Saves to Memory / Notes")
        }
    }
}
