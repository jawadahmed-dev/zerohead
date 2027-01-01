package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt

/** A part of the window whose width the owner sets. [name] is what it is kept under on this computer. */
internal class Sized(val name: String, val label: String, val usual: Dp, val least: Dp, val most: Dp, /** What the rest keeps. */ val rest: Dp)

internal val SIDEBAR = Sized("zerohead.sidebar_width", "Width of the sidebar", 256.dp, 200.dp, 440.dp, 380.dp)
internal val CHAT_PANEL = Sized("zerohead.bot_panel_width", "Width of the panel", 300.dp, 264.dp, 720.dp, 380.dp)
/** Today's path beside what is opened from it. */
internal val TODAY_PANE = Sized("zerohead.today_width", "Width of Today", 560.dp, 400.dp, 860.dp, 400.dp)
internal val LIST_PANE = Sized("zerohead.list_width", "Width of the list", 452.dp, 300.dp, 720.dp, 440.dp)

/** How wide a [Sized] part is now, kept as soon as it changes. */
@Stable
internal class KeptWidth(private val part: Sized, private val store: SettingsStore) {
    private var chosen by mutableStateOf(store.get(part.name)?.toIntOrNull()?.dp?.takeIf { it in part.least..part.most })

    /** In a window with [room] for it and the rest. */
    fun now(room: Dp): Dp = fit(chosen ?: part.usual, room)

    fun choose(width: Dp?, room: Dp) {
        chosen = width?.let { fit(it, room) }
        store.set(part.name, chosen?.value?.roundToInt()?.toString())
    }

    private fun fit(width: Dp, room: Dp) = width.coerceIn(part.least, maxOf(part.least, minOf(part.most, room - part.rest)))
}

@Composable
internal fun rememberWidth(part: Sized): KeptWidth {
    val desk = checkNotNull(LocalDesk.current)
    return remember(desk, part) { KeptWidth(part, desk.settings) }
}

private val STEP = 24.dp

/**
 * The edge between two parts. Drag it, use the arrow keys, or press it twice for its usual place. It
 * takes no room of its own: half of it lies over each side. [wider] is 1 when the part is on its
 * left, and -1 when it is on its right.
 */
@Composable
internal fun Edge(part: Sized, width: KeptWidth, room: Dp, wider: Int = 1, line: Boolean = false) {
    val desk = checkNotNull(LocalDesk.current)
    val keys = desk.keys
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    var dragged by remember { mutableStateOf(false) }
    val colors = Zh.colors
    val now = width.now(room)
    Box(Modifier.zIndex(1f).width(if (line) 1.dp else 0.dp).fillMaxHeight().then(if (line) Modifier.background(colors.line) else Modifier), Alignment.Center) {
        Box(
            Modifier.requiredWidth(11.dp).fillMaxHeight().hoverable(source).pointerHoverIcon(desk.sideways)
                .pointerInput(part, room, wider) {
                    var at = 0f
                    detectDragGestures(
                        onDragStart = {
                            dragged = true
                            at = width.now(room).toPx()
                        },
                        onDragEnd = { dragged = false }, onDragCancel = { dragged = false },
                    ) { change, by ->
                        change.consume()
                        at += wider * by.x
                        width.choose(at.toDp(), room)
                    }
                }
                .pointerInput(part, room) { detectTapGestures(onDoubleTap = { width.choose(null, room) }) }
                .onKeyEvent {
                    when {
                        keys.pressed(Shortcut.LEFT, it) -> true.also { width.choose(now - STEP * wider, room) }
                        keys.pressed(Shortcut.RIGHT, it) -> true.also { width.choose(now + STEP * wider, room) }
                        else -> false
                    }
                }
                .focusable(interactionSource = source)
                .semantics {
                    contentDescription = part.label
                    stateDescription = "${now.value.roundToInt()} wide"
                },
            Alignment.Center,
        ) {
            if (hovered || focused || dragged) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(if (focused) colors.text else colors.textMuted.copy(alpha = 0.6f)))
            }
        }
    }
}
