package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Type
import app.zerohead.mobile.theme.Zh

/* The calm lists of a phone: open on the page, with no box around them. */

/** The name of a group that only says what follows. What needs the owner has `slip`. */
internal val Type.quiet: TextStyle get() = body.copy(fontWeight = FontWeight(500))

/** That name over its group, in a window. */
@Composable
internal fun GroupName(text: String, count: Int = 0, modifier: Modifier = Modifier, top: Dp = 22.dp) = Text(
    if (count > 0) "$text, $count" else text, modifier.padding(top = top, bottom = 6.dp).semantics { heading() }, Zh.type.quiet, Zh.colors.textSecondary,
)

/** A little wider than the column on both sides, so that what is pressed has room around its character. */
internal fun Modifier.wider(by: Dp) = layout { measurable, constraints ->
    val out = by.roundToPx()
    val placed = measurable.measure(constraints.offset(horizontal = 2 * out))
    layout(placed.width - 2 * out, placed.height) { placed.placeRelative(-out, 0) }
}

/** What is folded, or stands on another screen ([open] is null), in one line with its number. */
@Composable
internal fun FoldLine(text: String, open: Boolean?, modifier: Modifier = Modifier, onClick: () -> Unit) = Row(
    modifier.wider(8.dp).press(onClick = onClick).semantics { if (open != null) stateDescription = if (open) "Open" else "Folded" }.heightIn(min = Finger).padding(horizontal = 8.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f, fill = false), Zh.type.quiet, Zh.colors.textSecondary)
    Icon(if (open == true) Lucide.ChevronDown else Lucide.ChevronRight, size = 16.dp, color = Zh.colors.textMuted)
}
