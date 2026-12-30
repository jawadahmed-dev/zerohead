package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.screens.tasks.TaskSeen
import app.zerohead.mobile.shell.Here

/**
 * Words that are not sent yet, under the [name] of what they are for. In a window they are there again after
 * a restart, as in a chat. A phone keeps them for as long as the screen is there. A form takes
 * [rememberUnsentForm], and what cannot be kept, such as a password, takes `HoldRestart`.
 */
@Composable
internal fun rememberDraft(here: Here, name: String): Draft {
    val drafts = LocalDesk.current?.drafts
    val key = here.key(name)
    val words = kept(drafts, key, "") {}
    return remember(words) { Draft(words) { drafts?.set(key, "") } }
}

@Stable
internal class Draft(words: MutableState<String>, private val drop: () -> Unit) : MutableState<String> by words {
    /** Sent. What is kept goes at once, because the box can be gone before it hears of it. */
    fun clear() {
        value = ""
        drop()
    }
}

/** The fields of one form that is not saved yet, kept in the same way. */
@Composable
internal fun rememberUnsentForm(here: Here, name: String): UnsentForm {
    val desk = LocalDesk.current
    val key = here.key(name)
    return remember(desk, key) { UnsentForm(key, desk) }
}

@Stable
internal class UnsentForm(private val key: String, private val desk: Desk?) {
    private val differs = mutableStateMapOf<String, Boolean>()

    /** Something in it is not saved. */
    val changed: Boolean get() = differs.values.any { it }

    /** One field, which is kept only while it is something else than the [saved] words. */
    @Composable
    fun words(field: String, saved: String = ""): MutableState<String> = kept(desk?.drafts, "$key/$field", saved) { differs[field] = it }

    /**
     * What the form was opened on, such as a revision, so that words from before a restart never overwrite
     * what somebody else saved meanwhile.
     */
    @Composable
    fun from(now: String): String {
        val drafts = desk?.drafts
        val from = rememberSaveable(key) { drafts?.get("$key/$FROM")?.ifEmpty { null } ?: now }
        if (drafts != null) LaunchedEffect(from, changed) { drafts.set("$key/$FROM", if (changed) from else "") }
        return from
    }

    /** There are words from before, for a page to say so. */
    fun waits(): Boolean = desk?.drafts?.get("$key/$FROM").orEmpty().isNotEmpty()

    /** Saved, or given up. */
    fun forget() {
        differs.clear()
        desk?.settings?.forget("$DRAFTS.$key/")
    }

    private companion object {
        const val FROM = "from"
    }
}

@Composable
private fun kept(drafts: Drafts?, key: String, saved: String, differs: (Boolean) -> Unit): MutableState<String> {
    val words = rememberSaveable(key) { mutableStateOf(drafts?.changed(key) ?: saved) }
    LaunchedEffect(words, saved) {
        snapshotFlow { words.value }.collect {
            differs(it != saved)
            drafts?.setChanged(key, it.takeIf { it != saved && (it.isNotBlank() || saved.isNotBlank()) })
        }
    }
    return words
}

/** As [Drafts] and the outbox of a chat name what they keep. */
private const val DRAFTS = "zerohead.draft"

/** The account whose words they are. */
internal const val WORDS_OF = "zerohead.words_of"

/** Only what is in the settings. `Desk.forgetUnsent` takes all of it. */
internal fun SettingsStore.forgetUnsent() {
    forget(DRAFTS)
    forget("zerohead.outbox")
    set(TaskSeen.NAME, null)
}

/** Quitting now loses nothing. */
val Desk.finished: Boolean get() = canRestart

/**
 * Quit from the tray, the menu or the last window. What is kept is there again at the next start. When
 * something is not, such as a form in a dialog, it asks once: [show] brings the window to the front.
 */
fun Desk.quitOrAsk(show: () -> Unit, quit: () -> Unit) {
    if (finished || quitting.value != null) return quit()
    quitting.value = quit
    show()
}

@Composable
internal fun QuitQuestion(desk: Desk) {
    val quit = desk.quitting.value ?: return
    ConfirmSheet(
        "Quit zerohead?", "Something here is not finished: words that are not sent or saved, a file, or a dialog that is open. It is lost when you quit. Your agents keep working.",
        "Quit", { desk.quitting.value = null }, calm = true,
    ) { quit() }
}
