package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.LocalPane
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.shell.LocalBarRoom
import app.zerohead.mobile.theme.Zh

/** The room on both sides of a screen (`.home-body` on a phone). */
val Sides = 16.dp

/** The same for what is docked under one. On a computer it lines up with the column over it. */
internal val LocalSides = compositionLocalOf { Sides }

/** How wide a screen's column gets on a computer: words, or a list with several columns of its own. */
enum class Wide(internal val most: Dp) { WORDS(760.dp), LIST(1240.dp) }

/**
 * One screen: a list that scrolls, and a [dock] that stays under it. [onBack] draws the way back
 * over it, as the pages for one thing have it (`.back-link`), with [backTo] as its words.
 */
@Composable
fun Screen(
    onBack: (() -> Unit)? = null,
    backTo: String = "Back",
    state: LazyListState = rememberLazyListState(),
    dock: (@Composable ColumnScope.() -> Unit)? = null,
    wide: Wide = Wide.WORDS,
    /** Over the first thing, on a phone. */
    top: Dp = 20.dp,
    content: LazyListScope.() -> Unit,
) {
    if (Zh.desk) return DeskScreen(onBack, backTo, state, dock, wide, content)
    // The bar floats over the end of the list, and what is docked stands over the bar.
    val bar = LocalBarRoom.current
    Column(Modifier.fillMaxSize().padding(bottom = if (dock != null) bar else 0.dp)) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state,
            PaddingValues(Sides, if (onBack != null) 6.dp else top, Sides, if (dock != null) 14.dp else 32.dp + bar),
        ) {
            if (onBack != null) item(key = "back") { BackLink(backTo, onBack) }
            content()
        }
        dock?.invoke(this)
    }
}

/** How far a screen's column stays from the edges of a place that is [room] wide. */
internal fun deskSides(room: Dp, wide: Wide): Dp = maxOf(if (room < 640.dp) 20.dp else 44.dp, (room - wide.most) / 2)

/** The same in a window: a column in the middle, as far from the edges as there is room. */
@Composable
private fun DeskScreen(
    onBack: (() -> Unit)?, backTo: String, state: LazyListState, dock: (@Composable ColumnScope.() -> Unit)?, wide: Wide, content: LazyListScope.() -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val sides = deskSides(maxWidth, wide)
    val arriving = rememberArriving(state)
    CompositionLocalProvider(LocalSides provides sides) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(sides, if (onBack != null) 14.dp else 26.dp, sides, if (dock != null) 14.dp else 40.dp)) {
                    arriving.some(this) {
                        if (onBack != null) item(key = "back") { DeskBack(backTo, onBack) }
                        content()
                    }
                }
                Bar(state)
            }
            dock?.invoke(this)
        }
    }
}

/** The way back, and in a pane beside its list the buttons that close it or give it all the room. */
@Composable
private fun DeskBack(text: String, onBack: () -> Unit) {
    val pane = LocalPane.current ?: return BackLink(text, onBack)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { if (pane.whole || !pane.first) BackLink(text, onBack) }
        PaneButtons()
    }
}

/** They close a pane beside its list, or give it all the room. */
@Composable
internal fun PaneButtons() {
    val pane = LocalPane.current ?: return
    pane.turn?.let { turn -> IconButton(if (pane.whole) Lucide.Minimize2 else Lucide.Maximize2, if (pane.whole) "Show the list" else "Hide the list", onClick = turn) }
    if (!pane.whole) IconButton(Lucide.X, "Close", key = Shortcut.CLOSE, onClick = pane.close)
}

@Composable
fun BackLink(text: String = "Back", onBack: () -> Unit) {
    val muted = Zh.colors.textMuted
    CenterLine(Modifier.press(onClick = onBack)) {
        Icon(Lucide.ArrowLeft, size = 15.dp, color = muted)
        Text(text, style = Zh.type.button.copy(fontWeight = Zh.type.body.fontWeight), color = muted)
    }
}
