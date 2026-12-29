package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.lib.PageView

/* The mouse and the keyboard of this computer in the bots' browser, as `BrowserViewerDrawer.tsx` has them. */

private val NAMES = mapOf(
    Key.Enter to "Enter", Key.NumPadEnter to "Enter", Key.Tab to "Tab", Key.Backspace to "Backspace", Key.Delete to "Delete", Key.Insert to "Insert",
    Key.DirectionUp to "ArrowUp", Key.DirectionDown to "ArrowDown", Key.DirectionLeft to "ArrowLeft", Key.DirectionRight to "ArrowRight",
    Key.MoveHome to "Home", Key.MoveEnd to "End", Key.PageUp to "PageUp", Key.PageDown to "PageDown",
    Key.F1 to "F1", Key.F2 to "F2", Key.F3 to "F3", Key.F4 to "F4", Key.F5 to "F5", Key.F6 to "F6",
    Key.F7 to "F7", Key.F8 to "F8", Key.F9 to "F9", Key.F10 to "F10", Key.F11 to "F11", Key.F12 to "F12",
)

/** With Ctrl held the system gives no letter, so it comes from the key. */
private val LETTERS = listOf(
    Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
    Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
).withIndex().associate { (at, key) -> key to 'a' + at } +
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).withIndex().associate { (at, key) -> key to '0' + at }

private const val ALT = 1
private const val CTRL = 2
private const val META = 4
private const val SHIFT = 8

private val KeyEvent.held get() =
    (if (isAltPressed) ALT else 0) or (if (isCtrlPressed) CTRL else 0) or (if (isMetaPressed) META else 0) or (if (isShiftPressed) SHIFT else 0)

private val PointerEvent.held get() = keyboardModifiers.let {
    (if (it.isAltPressed) ALT else 0) or (if (it.isCtrlPressed) CTRL else 0) or (if (it.isMetaPressed) META else 0) or (if (it.isShiftPressed) SHIFT else 0)
}

/** Turns the keys of this computer into those of the page. Esc is not among them: it gives the keyboard back. */
internal class PageKeys(private val mac: Boolean, /** What a paste puts into the page. */ private val copied: () -> String?) {
    private val down = mutableMapOf<Key, String>()

    /** The last key gave no letter by itself, such as an accent before its letter. The letter comes after it. */
    private var owed = false

    fun take(event: KeyEvent): PageInput? = when (event.type) {
        KeyEventType.KeyDown -> pressed(event)
        KeyEventType.KeyUp -> down.remove(event.key)?.let { PageInput.KeyUp(it, event.held) }
        else -> event.letter()?.takeIf { owed }?.let { PageInput.Type("$it").also { owed = false } }
    }

    private fun pressed(event: KeyEvent): PageInput? {
        owed = false
        val named = NAMES[event.key]
        val command = if (mac) event.isMetaPressed else event.isCtrlPressed && !event.isAltPressed
        val letter = event.letter()
        return when {
            // The page's own clipboard is empty, so what is copied here is what he means.
            command && event.key == Key.V -> copied()?.takeIf(String::isNotEmpty)?.let(PageInput::Type)
            named != null -> key(event, named, null)
            // Every page takes Ctrl for it, because Chromium on that computer may not be a Mac's.
            command || event.isCtrlPressed && !event.isAltPressed -> (LETTERS[event.key] ?: letter)?.let {
                PageInput.KeyDown("$it", null, event.held and META.inv() or CTRL).also { _ -> down[event.key] = "$it" }
            }
            letter == null -> null.also { owed = true }
            // AltGr is Ctrl and Alt together to the system, and only a letter to who presses it.
            event.isAltPressed -> PageInput.Type("$letter")
            else -> key(event, "$letter", "$letter")
        }
    }

    private fun key(event: KeyEvent, name: String, text: String?): PageInput {
        down[event.key] = name
        return PageInput.KeyDown(name, text, event.held)
    }

    private fun KeyEvent.letter(): Char? = utf16CodePoint.takeIf { it in 32..0xFFFE && it != 127 }?.toChar()?.takeUnless { it.isISOControl() || it.isSurrogate() }
}

/** The mouse is the page's while it is the owner's. [onPress] takes the keyboard there too. */
internal suspend fun PointerInputScope.mouse(view: () -> PageView, mac: Boolean, onPress: () -> Unit, send: (PageInput) -> Unit) = awaitPointerEventScope {
    val clicks = Clicks(4.dp.toPx())
    var inside = false
    while (true) step(view(), mac, clicks, inside, { inside = it }, onPress, send)
}

private class Clicks(private val near: Float) {
    /** What was held before this event: 1 left, 2 right, 4 middle, as a browser counts them. */
    var held = 0
    private var at = Offset.Zero
    private var since = 0L
    private var button = ""
    var count = 1
        private set

    fun press(place: Offset, now: Long, which: String) {
        count = if (which == button && now - since < 500 && (place - at).getDistance() < near) (count % 3) + 1 else 1
        at = place
        since = now
        button = which
    }
}

private suspend fun AwaitPointerEventScope.step(
    view: PageView, mac: Boolean, clicks: Clicks, inside: Boolean, hold: (Boolean) -> Unit, onPress: () -> Unit, send: (PageInput) -> Unit,
) {
    val event = awaitPointerEvent()
    val change = event.changes.first()
    val buttons = event.buttons.let { (if (it.isPrimaryPressed) 1 else 0) or (if (it.isSecondaryPressed) 2 else 0) or (if (it.isTertiaryPressed) 4 else 0) }
    // The one that changed.
    val button = when (buttons xor clicks.held) {
        2 -> "right"
        4 -> "middle"
        else -> "left"
    }
    clicks.held = buttons
    when (event.type) {
        PointerEventType.Press -> {
            onPress()
            val at = view.onPage(change.position) ?: return
            clicks.press(change.position, change.uptimeMillis, button)
            hold(true)
            send(PageInput.Down(at, button, clicks.count, event.held))
        }
        // Also when it is let go beside the page, or the page would keep the button down.
        PointerEventType.Release -> if (inside) {
            hold(buttons != 0)
            send(PageInput.Up(view.nearest(change.position), button, clicks.count, event.held))
        }
        PointerEventType.Move -> {
            val at = if (inside) view.nearest(change.position) else view.onPage(change.position) ?: return
            send(PageInput.Move(at, buttons, event.held))
        }
        PointerEventType.Scroll -> view.onPage(change.position)?.let {
            // One notch of a wheel is a hundred pixels in every browser. A trackpad of a Mac counts finer.
            send(PageInput.Scroll(it, change.scrollDelta * if (mac) 16f else 100f, event.held))
        }
        else -> return
    }
    event.changes.forEach { it.consume() }
}
