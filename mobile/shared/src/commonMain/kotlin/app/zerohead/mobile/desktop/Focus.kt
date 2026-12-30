package app.zerohead.mobile.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import app.zerohead.mobile.lib.PhoneFile
import kotlinx.coroutines.launch

/** In a text field on a computer Enter sends. Shift+Enter is the field's own new line. */
@Composable
internal fun Modifier.sendOnEnter(send: () -> Unit): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    return onPreviewKeyEvent { if (keys.pressed(Shortcut.SEND, it)) true.also { send() } else false }
}

/** The arrow keys go through what is inside, as Tab does. It has the focus as soon as it is there. */
@Composable
internal fun Modifier.arrowKeys(): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    val focus = LocalFocusManager.current
    val frame = remember { Frame() }
    LaunchedEffect(Unit) { frame.take() }
    return onKeyEvent {
        when {
            keys.pressed(Shortcut.DOWN, it) -> focus.moveFocus(FocusDirection.Next)
            keys.pressed(Shortcut.UP, it) -> focus.moveFocus(FocusDirection.Previous)
            else -> false
        }
    }.then(frame.stop())
}

/** The arrow keys go from a box to what was found for it, also while something is typed in the box. */
@Composable
internal fun Modifier.arrowsThrough(): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent {
        when {
            keys.pressed(Shortcut.DOWN, it) -> true.also { val _ = focus.moveFocus(FocusDirection.Next) }
            keys.pressed(Shortcut.UP, it) -> true.also { val _ = focus.moveFocus(FocusDirection.Previous) }
            else -> false
        }
    }
}

/**
 * A dialog on a computer: the focus starts on its first field, or for a question on the way out, and
 * Ctrl+Enter presses its main button from anywhere in it. Esc is the dialog's own, and [more] are
 * the keys of what it shows.
 */
@Composable
internal fun Modifier.dialogKeys(main: MainKey, more: Map<Shortcut, () -> Unit> = emptyMap()): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    val focus = LocalFocusManager.current
    val frame = remember { Frame() }
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        val level = keys.dialogs
        // Again when another dialog over this one took the focus with it, or its keys would reach nobody.
        snapshotFlow { keys.dialogs }.collect { open ->
            withFrameNanos {}
            if (open != level || inside) return@collect
            frame.take()
            // With the mouse in use only a field takes it, and with the keyboard the first thing there is.
            val _ = focus.moveFocus(FocusDirection.Next)
        }
    }
    return onPreviewKeyEvent { event ->
        val own = more.entries.firstOrNull { keys.pressed(it.key, event) }?.value
        if (own != null) true.also { own() }
        else if (!keys.pressed(Shortcut.CONFIRM, event)) false
        else true.also { main.press?.invoke() }
    }.onFocusChanged { inside = it.hasFocus }.then(frame.stop())
}

/**
 * The frame of a menu or a dialog. It has the focus until something inside takes it, so that keys
 * reach it from the start. From then on Tab goes past it: nobody would see that it is there.
 */
internal class Frame {
    private val here = FocusRequester()
    private var takes by mutableStateOf(true)

    fun take() {
        takes = true
        val _ = here.requestFocus()
    }

    fun stop(): Modifier = Modifier.focusRequester(here).onFocusChanged { if (it.hasFocus && !it.isFocused) takes = false }.focusProperties { canFocus = takes }.focusable()
}

/** In a window Tab leaves a field of several lines, as it leaves every other one, and writes nothing into it. */
@Composable
internal fun Modifier.tabLeaves(): Modifier {
    if (LocalDesk.current == null) return this
    val focus = LocalFocusManager.current
    val input = LocalInputModeManager.current
    return onPreviewKeyEvent {
        if (it.key != Key.Tab || it.isCtrlPressed || it.isAltPressed || it.isMetaPressed) return@onPreviewKeyEvent false
        if (it.type == KeyEventType.KeyDown) {
            // Without it only another field would take the focus.
            val _ = input.requestInputMode(InputMode.Keyboard)
            val _ = focus.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
        }
        true
    }
}

/** Pasting files or a picture gives them to [onFile]. Text goes on into the field. */
@Composable
internal fun Modifier.pasteFiles(on: Boolean = true, onFile: (Result<PhoneFile>) -> Unit): Modifier {
    val desk = LocalDesk.current ?: return this
    val scope = rememberCoroutineScope()
    val give by rememberUpdatedState(onFile)
    if (!on) return this
    return onPreviewKeyEvent { event ->
        if (!desk.keys.isPaste(event) || !desk.files.canPaste()) false
        else {
            scope.launch { desk.files.paste().forEach(give) }
            true
        }
    }
}

/** Files dropped anywhere on this are given to [onFile]. [onOver] says that some are held over it. */
@Composable
internal fun Modifier.dropFiles(on: Boolean = true, onOver: (Boolean) -> Unit = {}, onFile: (Result<PhoneFile>) -> Unit): Modifier {
    val desk = LocalDesk.current ?: return this
    val scope = rememberCoroutineScope()
    val give by rememberUpdatedState(onFile)
    val over by rememberUpdatedState(onOver)
    val takes by rememberUpdatedState(on)
    val target = remember(desk, scope) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) = over(true)
            override fun onExited(event: DragAndDropEvent) = over(false)
            override fun onEnded(event: DragAndDropEvent) = over(false)
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over(false)
                val read = desk.files.drop(event)
                scope.launch { read().forEach(give) }
                return true
            }
        }
    }
    return dragAndDropTarget({ takes && desk.files.canDrop(it) }, target)
}
