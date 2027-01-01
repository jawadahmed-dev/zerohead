package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Zh

@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Zh.colors.line))

/** Rows in a card have room at their sides. */
private val LocalInListCard = compositionLocalOf { false }

/** What a row's state is. The words beside it always say the same. */
enum class Tone { NONE, ALIVE, YOU, DONE }

/** A ring for "nothing yet", water for what runs, amber for what waits for the owner (`.dot`). */
@Composable
fun Dot(tone: Tone, modifier: Modifier = Modifier, size: Dp = 7.dp) {
    val colors = Zh.colors
    val fill = when (tone) {
        Tone.NONE -> null
        Tone.ALIVE -> colors.water
        Tone.YOU -> colors.light
        Tone.DONE -> colors.done
    }
    Box(modifier.size(size).then(if (fill != null) Modifier.background(fill, CircleShape) else Modifier.border(1.5.dp, colors.textMuted, CircleShape)))
}

/**
 * A line of a list that opens something: who or what is in front, a title, what stands under it and
 * what is at its end, with a hairline under it. A short list stands in a [ListCard].
 */
@Composable
fun ListRow(
    title: AnnotatedString,
    note: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    noteColor: Color = Zh.colors.textMuted,
    noteLines: Int = 1,
    line: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    under: (@Composable () -> Unit)? = null,
    /** Right after the title, such as a [RoleTag]. */
    beside: (@Composable () -> Unit)? = null,
    /** Closer to the next one, for the team on a phone. */
    close: Boolean = false,
) {
    val boxed = LocalInListCard.current
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier)
                .heightIn(min = if (close) 46.dp else 56.dp).padding(horizontal = if (boxed) 16.dp else 8.dp, vertical = if (boxed) 14.dp else if (close) 4.dp else 10.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                val style = Zh.type.body.copy(lineHeight = if (close) 19.sp else 20.sp, fontWeight = FontWeight(600))
                if (beside == null) Text(title, style = style)
                else androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = style)
                    beside()
                }
                if (!note.isNullOrBlank()) Text(note, style = Zh.type.small.copy(lineHeight = if (close) 16.sp else 17.5.sp), color = noteColor, maxLines = noteLines)
                under?.invoke()
            }
            trailing?.invoke(this)
        }
        if (line) Hairline()
    }
}

@Composable
fun ListRow(
    title: String,
    note: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    noteColor: Color = Zh.colors.textMuted,
    noteLines: Int = 1,
    line: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    under: (@Composable () -> Unit)? = null,
    /** Right after the title, such as a [RoleTag]. */
    beside: (@Composable () -> Unit)? = null,
    close: Boolean = false,
) = ListRow(AnnotatedString(title), note, onClick, modifier, noteColor, noteLines, line, leading, trailing, under, beside, close)

/** A state in words with its dot. Amber when it waits for the owner. */
@Composable
fun StateWords(tone: Tone, words: String, modifier: Modifier = Modifier, end: String? = null) =
    Row(modifier.fillMaxWidth().padding(top = 3.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Dot(tone, size = 6.dp)
        Text(words, Modifier.weight(1f), Zh.type.small, if (tone == Tone.YOU) Zh.colors.light else Zh.colors.textSecondary)
        if (end != null) Text(end, style = Zh.type.small, color = Zh.colors.textMuted)
    }

/** What something is doing now and the rest about it, under its title (`.state-line`). */
@Composable
fun StateLine(tone: Tone, words: String, rest: String, modifier: Modifier = Modifier) = androidx.compose.foundation.layout.FlowRow(
    modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(4.dp),
) {
    Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Dot(tone)
        Text(words, style = Zh.type.button)
    }
    if (rest.isNotEmpty()) Text(rest, style = Zh.type.button.copy(fontWeight = FontWeight(400)), color = Zh.colors.textSecondary)
}

/** One line that opens what stands under it (`.history-row`). */
@Composable
fun Fold(title: String, open: Boolean, onOpen: (Boolean) -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(CardShape).border(1.dp, Zh.colors.line, CardShape)) {
        Row(
            Modifier.fillMaxWidth().press { onOpen(!open) }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), Zh.type.button.copy(fontWeight = FontWeight(400)), Zh.colors.textSecondary)
            Icon(if (open) Lucide.ChevronUp else Lucide.ChevronDown, size = 15.dp, color = Zh.colors.textMuted)
        }
        if (open) Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), content = content)
    }

/** One thing that can be changed: its name small, what it is now, and a pencil when it can be pressed (`.line`). */
@Composable
fun EditRow(label: String, value: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, note: String? = null) = Column(modifier) {
    val desk = Zh.desk
    // In a window a short one is one line: its name, and at the right of it what it is now.
    if (desk && value.length <= 80 && '\n' !in value) Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).heightIn(min = 38.dp).padding(horizontal = 6.dp, vertical = 7.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(0.42f), Zh.type.small, Zh.colors.textMuted)
        Column(Modifier.weight(0.58f)) {
            Text(value, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp))
            if (!note.isNullOrBlank()) Text(note, style = Zh.type.small, color = Zh.colors.textMuted)
        }
        if (onClick != null) Icon(Lucide.Pencil, size = 14.dp, color = Zh.colors.textMuted)
    } else Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).heightIn(min = 56.dp).padding(horizontal = 2.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(label, style = Zh.type.small, color = Zh.colors.textMuted)
            Text(value, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp))
            if (!note.isNullOrBlank()) Text(note, style = Zh.type.small, color = Zh.colors.textMuted)
        }
        if (onClick != null) Icon(Lucide.Pencil, size = 15.dp, color = Zh.colors.textMuted)
    }
    Hairline()
}

/** The box a short list stands in: a raised card. */
@Composable
fun ListCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(LocalInListCard provides true) {
    Column(modifier.fillMaxWidth().clip(CardShape).background(Zh.colors.raised), content = content)
}

/** Work that is grouped, or that needs a decision: one step of surface colour and no line (`.slip`). */
@Composable
fun Raised(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Zh.colors.raised, CardShape).padding(16.dp),
    Arrangement.spacedBy(10.dp),
    content = content,
)

/** What an agent needs from the owner (`.needs-card`): the one card with an amber line. */
@Composable
fun NeedsCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Zh.colors.raised, CardShape).border(1.dp, Zh.colors.light.copy(alpha = 0.5f), CardShape).padding(16.dp),
    Arrangement.spacedBy(8.dp),
) {
    Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Dot(Tone.YOU)
        Text(title, style = Zh.type.strong)
    }
    content()
}

/** The box of the web's `ui.tsx`, with a line around it. */
@Composable
fun Card(modifier: Modifier = Modifier, pad: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val colors = Zh.colors
    val shape = CardShape
    Column(
        modifier.fillMaxWidth().clip(shape).background(colors.raised).border(1.dp, colors.line, shape).padding(pad),
        Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A label, a dotted line and what it leads to, on one line. Under each other when they do not fit. */
@Composable
internal fun Leader(modifier: Modifier, label: @Composable () -> Unit, value: @Composable () -> Unit) {
    val color = Zh.colors.textMuted
    Layout(
        {
            Box { label() }
            Box(Modifier.drawBehind { dots(color.copy(alpha = color.alpha * 0.75f), size.height / 2, 0.9.dp, 6.dp) })
            Box(contentAlignment = Alignment.TopEnd) { value() }
        },
        modifier,
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val least = 14.dp.roundToPx()
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val name = measurables[0].measure(loose)
        val room = width - name.width - 2 * gap - least
        val wanted = measurables[2].maxIntrinsicWidth(Constraints.Infinity)
        // A value may take two lines, but not a column of single words.
        val beside = wanted <= room || room >= width * 2 / 5
        val word = measurables[2].measure(if (beside) Constraints(maxWidth = minOf(room, width * 68 / 100).coerceAtLeast(0)) else loose)
        val dots = measurables[1].measure(Constraints.fixed(if (beside) (width - name.width - word.width - 2 * gap).coerceAtLeast(0) else 0, 3.dp.roundToPx()))
        if (beside) {
            val height = maxOf(name.height, word.height, constraints.minHeight)
            val first = androidx.compose.ui.layout.FirstBaseline
            val nameBase = name[first].takeIf { it != androidx.compose.ui.layout.AlignmentLine.Unspecified } ?: name.height
            val wordBase = word[first].takeIf { it != androidx.compose.ui.layout.AlignmentLine.Unspecified } ?: word.height
            val top = maxOf(nameBase, wordBase)
            val rest = maxOf(top - nameBase + name.height, top - wordBase + word.height)
            val down = ((height - rest) / 2).coerceAtLeast(0)
            layout(width, maxOf(height, rest)) {
                name.placeRelative(0, down + top - nameBase)
                word.placeRelative(width - word.width, down + top - wordBase)
                dots.placeRelative(name.width + gap, down + top - 3.dp.roundToPx())
            }
        } else {
            val height = maxOf(name.height + word.height, constraints.minHeight)
            layout(width, height) {
                name.placeRelative(0, 0)
                word.placeRelative(0, name.height)
            }
        }
    }
}

/** [long]: a sentence or more, under its label instead of at the end of the line. */
class Fact(val label: String, val value: String, val long: Boolean = false)

/** Label, dotted leader, value: one line for each (`.tk-facts`). */
@Composable
fun Facts(facts: List<Fact>, modifier: Modifier = Modifier) {
    val muted = Zh.colors.textMuted
    Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        for (fact in facts) {
            if (fact.long) {
                Column(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
                    Text(fact.label, color = muted)
                    Selectable { Text(fact.value) }
                }
            } else {
                Leader(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) {}, { Text(fact.label, color = muted) }) {
                    Text(fact.value, align = TextAlign.End)
                }
            }
        }
    }
}

/** A short label of its own, with an icon where it says a state (`Badges.tsx`). */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tone: Tone = Tone.NONE, strong: Boolean = false) {
    val colors = Zh.colors
    val shape = corner(6.dp)
    Row(
        modifier.background(colors.hover, shape).border(1.dp, if (strong) colors.fieldLine else colors.line, shape).padding(horizontal = 8.dp, vertical = 2.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        if (tone != Tone.NONE) Dot(tone, size = 8.dp) else if (icon != null) Icon(icon, size = 13.dp, color = colors.textSecondary)
        Text(text, style = Zh.type.small.copy(fontSize = 12.sp, fontWeight = FontWeight(500)), color = if (strong) colors.text else colors.textSecondary)
    }
}

/** The sun: how many things need the owner (`.needs-disc`). What it stands on says the same in words. */
@Composable
fun NeedsDisc(count: Int, modifier: Modifier = Modifier) = Box(
    // It stays round in large letters.
    with(androidx.compose.ui.platform.LocalDensity.current) { maxOf(22.dp, 22.sp.toDp()) }.let { side -> modifier.heightIn(min = side).widthIn(min = side) }
        .background(Zh.colors.needsDisc, androidx.compose.foundation.shape.CircleShape).padding(horizontal = 6.dp),
    Alignment.Center,
) {
    Text(
        if (count > 99) "99+" else "$count", Modifier.semantics { hideFromAccessibility() },
        Zh.type.small.copy(fontSize = 13.sp, lineHeight = 22.sp, fontWeight = FontWeight(700)), Zh.colors.needsDiscText,
    )
}

/** What somebody is here for, beside the name (`.role-tag`). */
@Composable
fun RoleTag(text: String, modifier: Modifier = Modifier, small: Boolean = false) = Text(
    text, modifier.background(Zh.colors.current, if (small) corner(6.dp) else ControlShape).padding(horizontal = if (small) 6.dp else 7.dp),
    Zh.type.small.copy(fontSize = if (small) 11.sp else 12.sp, lineHeight = if (small) 15.sp else 19.sp, fontWeight = FontWeight(500)), Zh.colors.textSecondary, maxLines = 1,
)

/** A number for the eye. [words] say it to a screen reader. */
@Composable
fun Count(count: Int, words: String, modifier: Modifier = Modifier, needsYou: Boolean = false) = Text(
    if (count > 99) "99+" else "$count",
    modifier.semantics { contentDescription = words },
    Zh.type.small.copy(fontSize = 12.sp, fontWeight = FontWeight(if (needsYou) 700 else 500)),
    if (needsYou) Zh.colors.light else Zh.colors.textMuted,
)

/** How much of a budget is used, 0 to 100, with the point where it warns. */
@Composable
fun BudgetBar(percent: Int, label: String, modifier: Modifier = Modifier, warnAt: Int? = null, height: Dp = 9.dp) {
    val colors = Zh.colors
    val part = percent.coerceIn(0, 100) / 100f
    Box(
        modifier.fillMaxWidth().height(height).clip(ControlShape).background(colors.current).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f)
        },
    ) {
        Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(colors.action))
        if (warnAt != null) {
            Box(
                Modifier.fillMaxWidth().fillMaxHeight().drawBehind {
                    drawRect(colors.textMuted, androidx.compose.ui.geometry.Offset(size.width * warnAt.coerceIn(0, 100) / 100f, 0f), androidx.compose.ui.geometry.Size(1.5.dp.toPx(), size.height))
                },
            )
        }
    }
}

/** Words as they were given or are sent: selectable, and never cut (`.tk-quote`). */
@Composable
fun Exact(text: String, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().border(1.dp, Zh.colors.line, ControlShape).padding(12.dp)) {
    Selectable { Text(text, style = Zh.type.code.copy(fontSize = 12.5.sp)) }
}

@Composable
fun RowScope.Chevron() = Icon(Lucide.ChevronRight, Modifier.align(Alignment.CenterVertically), color = Zh.colors.textMuted)
