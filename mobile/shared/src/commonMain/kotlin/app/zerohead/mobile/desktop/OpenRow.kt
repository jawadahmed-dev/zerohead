package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.theme.Zh

/**
 * A row of an open list in a window: the [face] of who it is about, the title, one [line] with what
 * happens now, and at the [end] when, over [endNote]. It stands on the page without a line or a box and
 * reaches a little over its column while the mouse is on it. [on], [alone] and [acts] are those of [DeskRow].
 */
@Composable
internal fun OpenRow(
    title: String,
    line: AnnotatedString?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** All of it for a screen reader, where a character says something that no word does. */
    said: String? = null,
    end: String? = null,
    endNote: String? = null,
    /** Its line is about something that goes on now. */
    alive: Boolean = false,
    lines: Int = 2,
    acts: List<Act> = emptyList(),
    on: Boolean = false,
    alone: Boolean = true,
    /** Another thing to press, before the row. */
    before: (@Composable () -> Unit)? = null,
    face: (@Composable () -> Unit)? = null,
    under: (@Composable ColumnScope.() -> Unit)? = null,
    columns: (@Composable RowScope.() -> Unit)? = null,
) = Acting(title, acts) {
    val colors = Zh.colors
    val focus = rememberWayBack(on, alone)
    Row(
        modifier.fillMaxWidth().wider(10.dp).focusRequester(focus).throughRows().clip(CardShape).background(if (on) colors.current else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        before?.invoke()
        Row(
            Modifier.weight(1f).then(if (onClick != null) Modifier.press(shape = CardShape, onClick = onClick) else Modifier)
                .semantics { if (on) selected = true; if (said != null) contentDescription = said }
                .heightIn(min = 52.dp).padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (face != null) Box(Modifier.width(40.dp).heightIn(min = 38.dp), Alignment.Center) { face() }
            Column(Modifier.weight(1f)) {
                Text(title, style = Zh.type.body.copy(lineHeight = 20.sp, fontWeight = FontWeight(650)), maxLines = 2)
                if (line != null && line.isNotEmpty()) Row(Modifier.padding(top = 1.dp), Arrangement.spacedBy(8.dp)) {
                    if (alive) Box(Modifier.heightIn(min = 19.dp), Alignment.Center) { Dot(Tone.ALIVE, size = 7.dp) }
                    Text(line, style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 19.sp), color = colors.textSecondary, maxLines = lines)
                }
                under?.invoke(this)
            }
            columns?.invoke(this)
            if (end != null || endNote != null || acts.isNotEmpty()) RowEnd(title, end, endNote, acts)
        }
    }
}

/** The mouse's right button and a key open what can be done with the row. */
@Composable
private fun Acting(title: String, acts: List<Act>, content: @Composable () -> Unit) =
    if (acts.isEmpty()) content() else Near { WithActs("More about $title", acts) { content() } }

/** When, over what it cost. While the mouse is near, the ⋯ stands there instead. */
@Composable
private fun RowEnd(title: String, end: String?, note: String?, acts: List<Act>) {
    val open = remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val away = acts.isNotEmpty() && (nearby || focused || open.value)
    Box(Modifier.onFocusChanged { focused = it.hasFocus }.widthIn(min = 44.dp), Alignment.CenterEnd) {
        Column(Modifier.alpha(if (away) 0f else 1f), horizontalAlignment = Alignment.End) {
            for (text in listOfNotNull(end, note)) Text(text, style = Zh.type.small.copy(lineHeight = 19.sp), color = Zh.colors.textMuted, maxLines = 1)
        }
        if (acts.isNotEmpty()) MoreButton("More about $title", acts, shy = true, state = open)
    }
}
