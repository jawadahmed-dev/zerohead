package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.input.pointer.PointerIcon
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.screens.data.DataDesk
import app.zerohead.mobile.screens.data.ThisComputer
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
    internal val canRestart: Boolean get() = keys.dialogs == 0 && !data.busy && holds.none { it() }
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

/** What was written and not sent, by the chat or task it is in. It is still there after a restart. */
internal class Drafts(private val settings: SettingsStore) {
    fun get(key: String): String = settings.get(name(key)).orEmpty()

    fun set(key: String, text: String) = settings.set(name(key), text.takeIf { it.isNotBlank() })

    private fun name(key: String) = "zerohead.draft.$key"
}
