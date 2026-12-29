package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import androidx.compose.ui.unit.dp

/** One way to press a [Shortcut]. [command] is Ctrl, and Cmd on a Mac. */
class Chord(val key: Key, val name: String, val command: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {
    internal fun matches(event: KeyEvent, mac: Boolean): Boolean {
        val main = if (mac) event.isMetaPressed else event.isCtrlPressed
        val other = if (mac) event.isCtrlPressed else event.isMetaPressed
        return event.key == key && main == command && !other && event.isShiftPressed == shift && event.isAltPressed == alt
    }

    /** "Ctrl+K", and "⌘K" on a Mac. */
    fun words(mac: Boolean): String =
        if (mac) (if (alt) "⌥" else "") + (if (shift) "⇧" else "") + (if (command) "⌘" else "") + name
        else listOfNotNull("Ctrl".takeIf { command }, "Alt".takeIf { alt }, "Shift".takeIf { shift }, name).joinToString("+")
}

private fun command(key: Key, name: String) = Chord(key, name, command = true)

/**
 * Every key of the app, and the only place that names one. [everywhere] ones are taken before what
 * has the focus sees them. The others belong to the thing they are about, which asks [Keys.pressed].
 */
enum class Shortcut(val part: String, val label: String, val everywhere: Boolean, vararg val chords: Chord) {
    SEARCH("Everywhere", "Search, or open anything", true, command(Key.K, "K")),
    CAPTURE("Everywhere", "Write a note", true, command(Key.Period, ".")),
    NEW_TASK("Everywhere", "New task", true, command(Key.N, "N")),
    SETTINGS("Everywhere", "Settings", true, command(Key.Comma, ",")),
    KEYS("Everywhere", "This list", true, command(Key.Slash, "/")),
    CLOSE("Everywhere", "Close, cancel or go back", false, Chord(Key.Escape, "Esc")),
    CONFIRM("Everywhere", "The main button of a dialog", false, command(Key.Enter, "Enter"), command(Key.NumPadEnter, "Enter")),

    PASTE("Writing", "Paste text, a picture or files", false, command(Key.V, "V"), Chord(Key.Insert, "Insert", shift = true)),
    SEND("Writing", "Send", false, Chord(Key.Enter, "Enter"), Chord(Key.NumPadEnter, "Enter")),
    NEW_LINE("Writing", "New line", false, Chord(Key.Enter, "Enter", shift = true), Chord(Key.NumPadEnter, "Enter", shift = true)),
    SAVE("Writing", "Save the page", true, command(Key.S, "S")),

    FIND("Chats", "Find in this chat", true, command(Key.F, "F")),
    FIND_NEXT("Chats", "The message found before this one", false, Chord(Key.Enter, "Enter"), Chord(Key.NumPadEnter, "Enter"), Chord(Key.F3, "F3")),
    FIND_BACK("Chats", "The message found after this one", false, Chord(Key.Enter, "Enter", shift = true), Chord(Key.F3, "F3", shift = true)),
    PANEL("Chats", "Show or hide the panel", true, command(Key.J, "J")),
    LATEST("Chats", "The newest message", true, command(Key.MoveEnd, "End")),

    MODEL_1("Choosing a model", "The first pinned one", false, command(Key.One, "1")),
    MODEL_2("Choosing a model", "The second", false, command(Key.Two, "2")),
    MODEL_3("Choosing a model", "The third", false, command(Key.Three, "3")),
    MODEL_4("Choosing a model", "The fourth", false, command(Key.Four, "4")),

    CARD_LEFT("The board", "Move the card one column to the left", false, Chord(Key.DirectionLeft, "←", alt = true)),
    CARD_RIGHT("The board", "Move the card one column to the right", false, Chord(Key.DirectionRight, "→", alt = true)),

    MOVE_UP("The team", "Move somebody one place up", false, Chord(Key.DirectionUp, "↑", alt = true)),
    MOVE_DOWN("The team", "Move somebody one place down", false, Chord(Key.DirectionDown, "↓", alt = true)),

    ZOOM_IN("The graph", "Zoom in", false, Chord(Key.Plus, "+"), Chord(Key.Plus, "+", shift = true), Chord(Key.Equals, "+"), Chord(Key.Equals, "+", shift = true), Chord(Key.NumPadAdd, "+")),
    ZOOM_OUT("The graph", "Zoom out", false, Chord(Key.Minus, "-"), Chord(Key.NumPadSubtract, "-")),
    FIT("The graph", "Fit everything", false, Chord(Key.Zero, "0"), Chord(Key.NumPad0, "0")),
    MAP_UP("The graph", "Move the map up", false, Chord(Key.DirectionUp, "↑", shift = true)),
    MAP_DOWN("The graph", "Move the map down", false, Chord(Key.DirectionDown, "↓", shift = true)),
    MAP_LEFT("The graph", "Move the map left", false, Chord(Key.DirectionLeft, "←", shift = true)),
    MAP_RIGHT("The graph", "Move the map right", false, Chord(Key.DirectionRight, "→", shift = true)),

    TEAMMATE_UP("The team", "Move the teammate one place up", false, Chord(Key.DirectionUp, "↑", alt = true)),
    TEAMMATE_DOWN("The team", "Move the teammate one place down", false, Chord(Key.DirectionDown, "↓", alt = true)),

    MENU("Lists and edges", "What can be done with it", false, Chord(Key.F10, "F10", shift = true), Chord(Key.Menu, "Menu")),
    UP("Lists and edges", "The one above", false, Chord(Key.DirectionUp, "↑")),
    DOWN("Lists and edges", "The one below", false, Chord(Key.DirectionDown, "↓")),
    PICK("Lists and edges", "Choose it", false, Chord(Key.Enter, "Enter"), Chord(Key.NumPadEnter, "Enter"), Chord(Key.Tab, "Tab")),
    LEFT("Lists and edges", "Move an edge to the left", false, Chord(Key.DirectionLeft, "←")),
    RIGHT("Lists and edges", "Move an edge to the right", false, Chord(Key.DirectionRight, "→")),
}

/** Who answers which key now. The last one that asked for a key gets it first. */
@Stable
class Keys(val mac: Boolean) {
    private class Taker(val shortcut: Shortcut, val take: () -> Boolean)

    private val takers = mutableListOf<Taker>()

    /** How many dialogs are open. Under one no key of the app does anything. */
    internal var dialogs by mutableIntStateOf(0)

    fun words(shortcut: Shortcut): String = shortcut.chords.first().words(mac)

    /** Whether [event] is this key going down. */
    fun pressed(shortcut: Shortcut, event: KeyEvent): Boolean = event.type == KeyEventType.KeyDown && shortcut.chords.any { it.matches(event, mac) }

    /** Something has the whole keyboard, such as a page in the bots' browser. Only Esc is left to the app. */
    internal var lent = false

    internal fun isPaste(event: KeyEvent) = pressed(Shortcut.PASTE, event)

    /** Before what has the focus sees it. */
    internal fun before(event: KeyEvent): Boolean = !lent && take(event, everywhere = true)

    /** What nobody under the focus wanted. */
    fun after(event: KeyEvent): Boolean = take(event, everywhere = true) || take(event, everywhere = false)

    private fun take(event: KeyEvent, everywhere: Boolean): Boolean {
        if (dialogs > 0 || event.type != KeyEventType.KeyDown) return false
        return takers.asReversed().toList().any { it.shortcut.everywhere == everywhere && pressed(it.shortcut, event) && it.take() }
    }

    /** What a menu of the system does for a key. */
    fun does(shortcut: Shortcut): Boolean = dialogs == 0 && takers.asReversed().toList().any { it.shortcut == shortcut && it.take() }

    internal fun add(shortcut: Shortcut, take: () -> Boolean): () -> Unit {
        val taker = Taker(shortcut, take)
        takers += taker
        return { takers -= taker }
    }
}

/** While this is on the screen, [shortcut] does [take], unless it gives false: then the one before is asked. */
@Composable
internal fun OnKey(shortcut: Shortcut, on: Boolean = true, take: () -> Boolean) {
    val keys = LocalDesk.current?.keys ?: return
    val now by rememberUpdatedState(take)
    if (on) DisposableEffect(keys, shortcut) {
        val remove = keys.add(shortcut) { now() }
        onDispose(remove)
    }
}

/** All of them, under the part of the app they belong to. */
@Composable
internal fun KeysSheet(keys: Keys, close: () -> Unit) = Sheet("Keys", close, large = true, out = { PlainButton("Close", onClick = close) }) {
    for ((part, all) in Shortcut.entries.groupBy { it.part }) {
        Label(part, top = 18.dp)
        Facts(all.map { Fact(it.label, keys.words(it)) }, Modifier.semantics { contentDescription = "Keys, $part" })
    }
}
