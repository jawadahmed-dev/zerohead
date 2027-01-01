package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.BackLink
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Entry
import app.zerohead.mobile.parts.PaneButtons
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.theme.Zh

/* What stands over a list in a window, and over what is opened beside it. */

/** What looks through a list. It has the icon, so the words in it can be few. */
@Composable
internal fun SearchBox(value: String, onValue: (String) -> Unit, label: String, modifier: Modifier = Modifier, placeholder: String = label, onGo: (() -> Unit)? = null) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val colors = Zh.colors
    val shape = corner(18.dp)
    val style = Zh.type.field
    Entry(
        value, onValue, modifier.fillMaxWidth().semantics { contentDescription = label }, style, TextFieldLineLimits.SingleLine, interactions,
        enabled = true, readOnly = false, KeyboardOptions.Default, onGo,
    ) { inner ->
        Row(
            Modifier.fillMaxWidth().background(colors.raised, shape).border(if (focused) 2.dp else 1.dp, if (focused) colors.text else colors.fieldLine, shape)
                .heightIn(min = 36.dp).padding(horizontal = 13.dp, vertical = 5.dp),
            Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
        ) {
            Icon(Lucide.Search, size = 16.dp, color = colors.textSecondary)
            Box(Modifier.weight(1f), Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, Modifier.semantics { hideFromAccessibility() }, style, colors.textMuted, maxLines = 1)
                inner()
            }
        }
    }
}

/** From here on the search stands on the line of the name. */
private val ONE_LINE = 600.dp

/** The name of a section, with its [search] and what can be done on the same line. In a narrow list the search is under them. */
@Composable
internal fun ListHead(title: String, sub: String? = null, modifier: Modifier = Modifier, search: (@Composable () -> Unit)? = null, acts: (@Composable () -> Unit)? = null) = Layout(
    {
        Column {
            Text(title, Modifier.semantics { heading() }, Zh.type.say)
            if (sub != null) Text(sub, Modifier.padding(top = 3.dp), color = Zh.colors.textSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { acts?.invoke() }
        Box { search?.invoke() }
    },
    modifier,
) { (name, buttons, field), constraints ->
    // One layout for both, so that a search that is being typed in keeps its keys when a pane opens.
    val wide = constraints.maxWidth
    val gap = 14.dp.roundToPx()
    val one = wide >= ONE_LINE.roundToPx()
    val end = buttons.measure(Constraints(maxWidth = wide))
    val rest = (wide - end.width - if (end.width > 0) gap else 0).coerceAtLeast(0)
    val find = field.measure(if (search == null) Constraints.fixed(0, 0) else Constraints.fixedWidth(if (one) minOf(264.dp.roundToPx(), rest / 2) else wide))
    val start = name.measure(Constraints(maxWidth = if (one && search != null) (rest - find.width - gap).coerceAtLeast(0) else rest))
    val line = 40.dp.roundToPx()
    val high = maxOf(start.height, line)
    val under = !one && search != null
    layout(wide, high + if (under) gap + find.height else 0) {
        start.placeRelative(0, maxOf(0, (line - start.height) / 2))
        end.placeRelative(wide - end.width, maxOf(0, (line - end.height) / 2))
        if (under) find.placeRelative(0, high + gap)
        else if (search != null) find.placeRelative(wide - end.width - (if (end.width > 0) gap else 0) - find.width, maxOf(0, (line - find.height) / 2))
    }
}

/**
 * The name of what is opened, on the line of the pane's own buttons. Everything that is done seldom is
 * in [acts]. The `Screen` under it has no way back of its own.
 */
@Composable
internal fun PaneHead(
    title: String, onBack: (() -> Unit)?, backTo: String = "Back", sub: AnnotatedString? = null, acts: List<Act> = emptyList(),
    modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null,
) = Column(modifier.fillMaxWidth()) {
    val pane = LocalPane.current
    if (onBack != null && (pane == null || pane.whole || !pane.first)) BackLink(backTo, onBack)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        if (leading != null) Box(Modifier.padding(end = 10.dp)) { leading() }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, Modifier.padding(top = 1.dp).semantics { heading() }, Zh.type.ticketTitle)
            if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 5.dp), Zh.type.small, Zh.colors.textSecondary)
        }
        if (acts.isNotEmpty()) MoreButton("More for $title", acts)
        PaneButtons()
    }
}

/** A line over every screen, beside the sidebar and as far from the edge of the window. */
@Composable
internal fun Modifier.plate(): Modifier = padding(start = AIR, end = AIR, top = AIR).clip(CardShape).background(Zh.colors.raised)
