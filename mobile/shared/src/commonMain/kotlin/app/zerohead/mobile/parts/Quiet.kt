package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Type
import app.zerohead.mobile.theme.Zh

/* The calm lists: open on the page, with no box around them. */

/** The name of a group that only says what follows. What needs the owner has `slip`. */
internal val Type.quiet: TextStyle get() = body.copy(fontWeight = FontWeight(500))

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

/** The name of the group that needs the owner: the sun with its number, as large as the words beside it. They say the same. */
@Composable
internal fun NeedsHead(count: Int, modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(if (Zh.desk) 12.dp else 10.dp), Alignment.CenterVertically) {
    val side = if (Zh.desk) 28.dp else 24.dp
    Box(Modifier.size(side * LocalDensity.current.fontScale.coerceAtLeast(1f)).background(Zh.colors.needsDisc, CircleShape), Alignment.Center) {
        Text(
            if (count > 99) "99+" else "$count", Modifier.semantics { hideFromAccessibility() },
            Zh.type.small.copy(fontSize = if (count > 99) 10.sp else 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(700)), Zh.colors.needsDiscText, maxLines = 1,
        )
    }
    val words = if (count == 1) "Needs you" else "Need you"
    Text(words, Modifier.semantics { heading(); contentDescription = "$words, $count" }, Zh.type.slip)
}

/** The name of any other group, such as "Working, 3". */
@Composable
internal fun QuietHead(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, Zh.type.quiet, Zh.colors.textSecondary)

/** That name over its group in a window, with how many there are. */
@Composable
internal fun GroupName(text: String, count: Int = 0, top: Dp = 22.dp) = QuietHead(if (count > 0) "$text, $count" else text, Modifier.padding(top = top, bottom = 6.dp))
