package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.toRoute
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** One thing that can be done with a row. */
internal class Act(val text: String, val icon: ImageVector? = null, val enabled: Boolean = true, val does: () -> Unit)

/**
 * A row with several actions in a window. They open at its ⋯, which [content] puts where it belongs
 * and which shows while the mouse is near or it has the focus, with the right mouse button where that
 * was pressed, and with the key for it. On a phone there is only the [content].
 */
@Composable
internal fun WithActs(name: String, acts: List<Act>, content: @Composable (more: @Composable () -> Unit) -> Unit) {
    val keys = LocalDesk.current?.keys
    if (keys == null || acts.isEmpty()) return content {}
    var open by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf<IntOffset?>(null) }

    @Composable
    fun Items(close: () -> Unit) = acts.forEach { act ->
        MenuItem(act.text, {
            close()
            act.does()
        }, act.icon, enabled = act.enabled)
    }

    Near {
        Box(
            Modifier.onKeyEvent { keys.pressed(Shortcut.MENU, it) && true.also { open = true } }.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed) continue
                        event.changes.forEach { it.consume() }
                        at = event.changes.first().position.round()
                    }
                }
            },
        ) {
            content {
                Box {
                    IconButton(Lucide.Ellipsis, "More about $name", Modifier.shyly(open)) { open = true }
                    if (open) Menu("More about $name", { open = false }) { Items { open = false } }
                }
            }
            at?.let { place -> Box(Modifier.offset { place }.size(0.dp)) { Menu("More about $name", { at = null }, end = false) { Items { at = null } } } }
        }
    }
}

/**
 * One line of a list in a window: who or what is in front, [over] the title what kind of thing it is,
 * and at the end what else is known of it, in columns. [on] says that it stands beside the list now.
 * When that is closed, and nothing else is there ([alone]), the row has the focus again.
 */
@Composable
internal fun DeskRow(
    title: AnnotatedString,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    over: AnnotatedString? = null,
    note: String? = null,
    noteColor: Color = Zh.colors.textSecondary,
    noteLines: Int = 1,
    titleLines: Int = 2,
    acts: List<Act> = emptyList(),
    on: Boolean = false,
    alone: Boolean = true,
    line: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    under: (@Composable ColumnScope.() -> Unit)? = null,
    columns: (@Composable RowScope.() -> Unit)? = null,
) = WithActs(title.text, acts) { more ->
    val colors = Zh.colors
    val focus = remember { FocusRequester() }
    var was by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(on, alone) {
        if (was && !on && alone) {
            withFrameNanos {}
            // With the mouse in use nothing takes the focus.
            val _ = runCatching { focus.requestFocus(FocusDirection.Enter) }
        }
        was = on
    }
    Column(modifier.focusRequester(focus).throughRows()) {
        Row(
            Modifier.fillMaxWidth().background(if (on) colors.current else Color.Transparent, ControlShape)
                .then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).semantics { if (on) selected = true }
                .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                if (over != null) Text(over, style = Zh.type.small, color = colors.textMuted, maxLines = 1)
                Text(title, style = Zh.type.body.copy(fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight(600)), maxLines = titleLines)
                if (!note.isNullOrBlank()) Text(note, style = Zh.type.small.copy(lineHeight = 18.sp), color = noteColor, maxLines = noteLines)
                under?.invoke(this)
            }
            columns?.invoke(this)
            more()
        }
        if (line) Hairline()
    }
}

/** The arrow keys go from row to row. */
@Composable
internal fun Modifier.throughRows(): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    val focus = LocalFocusManager.current
    return onKeyEvent {
        when {
            keys.pressed(Shortcut.DOWN, it) -> true.also { val _ = focus.moveFocus(FocusDirection.Down) }
            keys.pressed(Shortcut.UP, it) -> true.also { val _ = focus.moveFocus(FocusDirection.Up) }
            else -> false
        }
    }
}

/** What stands beside this list now. Null on a phone, while the list is alone, and for a screen that is not such a list. */
@Composable
internal fun Here.standsBeside(): NavBackStackEntry? {
    if (!Zh.desk || LocalLifecycleOwner.current is NavBackStackEntry) return null
    val at by nav.currentBackStackEntryAsState()
    return at?.takeUnless { it.destination.hasRoute<NothingRoute>() }
}

/** The ID of [T] when that is what stands there. */
internal inline fun <reified T : Any> NavBackStackEntry?.idOf(id: (T) -> String): String? = this?.takeIf { it.destination.hasRoute<T>() }?.toRoute<T>()?.let(id)

/** A screen that is drawn for the room it has. On a phone it is told nothing of it. */
@Composable
internal fun Room(content: @Composable (width: Dp) -> Unit) = if (Zh.desk) BoxWithConstraints { content(maxWidth) } else content(0.dp)

/** Two parts of a page beside each other where each has [least], and else one under the other. */
@Composable
internal fun TwoParts(least: Dp = 380.dp, first: Float = 1f, gap: Dp = 40.dp, one: @Composable ColumnScope.() -> Unit, other: @Composable ColumnScope.() -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < least * 2 + gap) Column(Modifier.fillMaxWidth()) {
            one()
            other()
        } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
            Column(Modifier.weight(first), content = one)
            Column(Modifier.weight(1f), content = other)
        }
    }

/** Cards beside each other, as many as have [least] of room, in the order they are read. */
@Composable
internal fun Tiles(count: Int, least: Dp = 360.dp, gap: Dp = 14.dp, tile: @Composable (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val beside = ((maxWidth + gap) / (least + gap)).toInt().coerceIn(1, maxOf(1, count))
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        for (column in 0..<beside) Column(Modifier.weight(1f), Arrangement.spacedBy(gap)) {
            for (at in column..<count step beside) tile(at)
        }
    }
}
