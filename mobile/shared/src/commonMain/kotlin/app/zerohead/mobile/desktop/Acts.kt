package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem

/** One thing that can be done with a row or a tile. */
internal class Act(val label: String, val icon: ImageVector? = null, val enabled: Boolean = true, val run: () -> Unit)

/**
 * A right click anywhere on [content], or [Shortcut.MENU] while the focus is in it, opens [acts] where
 * it happened. Nobody can see that it is there, so [MoreButton] or the row's page offers the same. On
 * a phone it is only [content].
 */
@Composable
internal fun WithActs(title: String, acts: List<Act>, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val keys = LocalDesk.current?.keys
    if (keys == null || acts.isEmpty()) return Box(modifier) { content() }
    var at by remember { mutableStateOf<IntOffset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier.onSizeChanged { size = it }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    // Before what is inside sees it, or the press would open the row too.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed) continue
                    event.changes.forEach { it.consume() }
                    at = event.changes.first().position.round()
                }
            }
        }.onKeyEvent { event ->
            if (!keys.pressed(Shortcut.MENU, event)) false
            else true.also { at = IntOffset(size.width / 8, size.height / 2) }
        },
    ) {
        content()
        at?.let { where -> Menu(title, { at = null }, at = where) { Items(acts) { at = null } } }
    }
}

/** The same behind a button. [title] is its name, such as "More for Pricing". A [shy] one is only seen near the mouse, in a `Near`. */
@Composable
internal fun MoreButton(title: String, acts: List<Act>, modifier: Modifier = Modifier, shy: Boolean = false, state: MutableState<Boolean> = remember { mutableStateOf(false) }) {
    var open by state
    Box(modifier) {
        IconButton(Lucide.Ellipsis, title, if (shy) Modifier.shyly(open) else Modifier) { open = true }
        if (open) Menu(title, { open = false }) { Items(acts) { open = false } }
    }
}

@Composable
private fun Items(acts: List<Act>, close: () -> Unit) {
    for (act in acts) MenuItem(act.label, { close(); act.run() }, act.icon, enabled = act.enabled)
}
