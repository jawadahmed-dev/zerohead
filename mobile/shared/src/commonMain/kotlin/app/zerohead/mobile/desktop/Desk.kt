package app.zerohead.mobile.desktop

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.screens.data.DataDesk
import app.zerohead.mobile.screens.data.ThisComputer
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the window of the desktop app gives the screens. It is null on a phone, so a shared screen
 * asks `LocalDesk.current` for what only a computer has, and `Zh.desk` for how it is drawn.
 */
@Stable
class Desk internal constructor(
    val keys: Keys,
    internal val files: DeskFiles,
    internal val settings: SettingsStore,
    /** The mouse over an edge that can be dragged. */
    internal val sideways: PointerIcon = PointerIcon.Hand,
    internal val system: DeskSystem = DeskSystem.None,
    computer: ThisComputer = ThisComputer.None,
    internal val waiting: WaitingFiles = InMemory(),
) {
    /** Saving somebody's data, setting up from it and removing zerohead (`screens/data/`). */
    internal val data = DataDesk(computer)

    /** A place in the app somebody asked for from outside: a pressed notification, or a link. */
    val pressed = MutableStateFlow<Pressed?>(null)

    /** Where a press on the icon's first line leads. */
    var leads: () -> Unit = {}
        private set

    internal fun say(board: BoardWords, go: (Pressed?) -> Unit) {
        leads = { go(board.leads) }
        system.say(board)
    }

    internal val drafts = Drafts(settings)
    internal val holds = androidx.compose.runtime.mutableStateListOf<() -> Boolean>()

    /** Quit was pressed while something was not finished, and that is asked about (`Unsent.kt`). */
    internal val quitting = androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null)
    internal val canRestart: Boolean get() = keys.dialogs == 0 && !data.busy && holds.none { it() } && outboxes.values.none(Outbox::sends)

    /** The company in the window, for who opens a screen from outside of it. */
    internal var here: Here? = null

    private val outboxes = androidx.compose.runtime.mutableStateMapOf<String, Outbox>()

    /** One for each computer, which stays while another one is shown. */
    internal fun outbox(place: String): Outbox = outboxes.getOrPut(place) { Outbox(settings, place, waiting) }

    /** The window is drawn without a graphics card, so nothing in it moves by itself. */
    var slow by mutableStateOf(false)

    /** What was written belongs to who was signed in. After a sign-out nothing of it is on this computer. */
    internal suspend fun forgetUnsent() {
        outboxes.values.forEach { it.forgetAll() }
        settings.forgetUnsent()
        waiting.clear()
    }

    /**
     * [account] is signed in. The words of another one go, also when the app was closed before it could do that.
     * The same person who signs in again finds everything.
     */
    internal suspend fun wordsBelongTo(account: String) {
        val before = settings.get(WORDS_OF)
        if (before == account) return
        settings.set(WORDS_OF, account)
        if (before != null) forgetUnsent()
    }

    /** Whether somebody can see the window. The screens take it for a phone's "in the foreground". */
    val seen = WindowSeen()
}

/**
 * The window is on the screen, whether it has the keyboard or not. Compose itself counts a window
 * that lost the keyboard as paused, which would stop a reply that is being read beside something
 * else, and one in the tray as open, which would tell the computer that its owner is reading.
 */
class WindowSeen internal constructor() : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    private var on = true
    override val lifecycle: Lifecycle get() = registry

    /** Only on the window's own thread. */
    fun set(on: Boolean) {
        this.on = on
        registry.currentState = if (on) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    internal fun begin() = set(on)
}

val LocalDesk = staticCompositionLocalOf<Desk?> { null }

/** A file that lies on this computer for a while, so that another program can take it. */
internal interface Kept

/** Files that come from another program or go to one. */
internal interface DeskFiles {
    /** Files or a picture are on the clipboard, and no text. Quick, because a key waits for it. */
    fun canPaste(): Boolean

    suspend fun paste(): List<Result<PhoneFile>>

    fun canDrop(event: DragAndDropEvent): Boolean

    /** To call while the drop is going on. What it gives reads the files later. */
    fun drop(event: DragAndDropEvent): suspend () -> List<Result<PhoneFile>>

    /** Null where nothing can be given to another program. */
    suspend fun keep(file: PhoneFile): Kept? = null

    fun copy(file: Kept) = Unit

    /** The words on the clipboard. */
    fun copiedText(): String? = null

    /** What is dragged out of the window. */
    fun drag(file: Kept): DragAndDropTransferData? = null

    /** There is a system here that can be asked for a folder or a file. */
    val asks: Boolean get() = false

    /** The system's dialog for a folder. Null when none was chosen. Ask `Here.onThisDisk` first. */
    suspend fun folder(title: String, from: String?): String? = null

    /** The path of one file with one of these [endings]. */
    suspend fun file(title: String, endings: List<String>): String? = null

    /** Where to write a file called [name]. The system asks before it takes one that is there. */
    suspend fun target(title: String, name: String): String? = null
}

/** A dialog brings a "seen" of its own, and in a window that is not the app's. */
@Composable
internal fun StillSeen(content: @Composable () -> Unit) {
    val seen = LocalDesk.current?.seen ?: return content()
    CompositionLocalProvider(LocalLifecycleOwner provides seen, content)
}

/** Under a dialog no key of the app does anything. Called by every dialog. */
@Composable
internal fun OverTheDesk() {
    val keys = LocalDesk.current?.keys ?: return
    DisposableEffect(keys) {
        keys.dialogs++
        onDispose { keys.dialogs-- }
    }
}

/** A dialog's main button, for Ctrl+Enter. The last one drawn is the one on the right. */
internal class MainKey {
    var press: (() -> Unit)? = null
}

internal val LocalMainKey = compositionLocalOf<MainKey?> { null }
