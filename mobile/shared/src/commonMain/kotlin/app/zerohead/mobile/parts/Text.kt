package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh

/** All words of the app. Without a [color] they have the one of the place they stand in. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = Zh.type.body,
    color: Color = Color.Unspecified,
    align: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    onLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val ink = if (color != Color.Unspecified) color else if (style.color != Color.Unspecified) style.color else Zh.ink
    BasicText(text, modifier, style.merge(color = ink, textAlign = align), onLayout, overflow, softWrap, maxLines)
}

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Zh.type.body,
    color: Color = Color.Unspecified,
    align: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    softWrap: Boolean = true,
) = Text(AnnotatedString(text), modifier, style, color, align, maxLines, overflow, softWrap)

/** A sentence with bold names in it: `rich { bold(agent.name); append(" asks") }`. */
fun rich(build: AnnotatedString.Builder.() -> Unit): AnnotatedString = buildAnnotatedString(build)

fun AnnotatedString.Builder.bold(text: String) = withStyle(SpanStyle(fontWeight = FontWeight(650))) { append(text) }

fun AnnotatedString.Builder.colored(text: String, color: Color) = withStyle(SpanStyle(color = color)) { append(text) }

private const val AMBER_LINE = "amber-line"

/** A sentence whose middle has the amber line of a [Say]: what needs the owner. */
fun underlined(before: String, middle: String, after: String): AnnotatedString = buildAnnotatedString {
    append(before)
    if (middle.isNotEmpty()) {
        pushStringAnnotation(AMBER_LINE, "")
        append(middle)
        pop()
    }
    append(after)
}

/** The web's underline: 2 thick, 0.17em under the letters, in its own colour. */
@Composable
private fun Modifier.amberLine(text: AnnotatedString, layout: () -> TextLayoutResult?): Modifier {
    val marked = text.getStringAnnotations(AMBER_LINE, 0, text.length)
    if (marked.isEmpty()) return this
    val amber = Zh.colors.light
    return drawBehind {
        val laid = layout() ?: return@drawBehind
        val down = laid.layoutInput.style.fontSize.toPx() * 0.17f
        for (range in marked) {
            for (line in laid.getLineForOffset(range.start)..laid.getLineForOffset(range.end - 1)) {
                val from = maxOf(range.start, laid.getLineStart(line))
                val to = minOf(range.end, laid.getLineEnd(line, visibleEnd = true))
                val y = laid.getLineBaseline(line) + down
                drawRect(amber, Offset(laid.getHorizontalPosition(from, true), y), Size(laid.getHorizontalPosition(to, true) - laid.getHorizontalPosition(from, true), 2.dp.toPx()))
            }
        }
    }
}

/** A screen's sentence and what stands under it (`.say`, `.sub`). One made with [underlined] has the amber line. */
@Composable
fun Say(title: AnnotatedString, sub: String? = null, modifier: Modifier = Modifier, more: @Composable ColumnScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth()) {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        Text(title, Modifier.padding(top = 3.dp).amberLine(title) { layout }.semantics { heading() }, Zh.type.say, onLayout = { layout = it })
        if (sub != null) Sub(sub)
        more()
    }
}

@Composable
fun Say(title: String, sub: String? = null, modifier: Modifier = Modifier, more: @Composable ColumnScope.() -> Unit = {}) =
    Say(AnnotatedString(title), sub, modifier, more)

@Composable
fun Sub(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = 8.dp), Zh.type.sub, Zh.colors.textSecondary)

/** The name of a part of a screen (`.label`). */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, top: Dp = 26.dp) = Text(
    text,
    modifier.padding(top = top, bottom = if (Zh.look.alpine) 10.dp else 6.dp).semantics { heading() },
    Zh.type.label,
    if (Zh.look.alpine) Zh.colors.text else Zh.colors.textMuted,
)

/** Supporting words, small and quiet. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = Zh.colors.textMuted, align: TextAlign = TextAlign.Unspecified) =
    Text(text, modifier, Zh.type.small, color, align)

/** Underlined words that open something, on a line of their own. */
@Composable
fun TextLink(text: String, modifier: Modifier = Modifier, style: TextStyle = Zh.type.small, onClick: () -> Unit) {
    CenterLine(modifier.press(Role.Button, onClick = onClick).widthIn(min = Finger)) {
        Text(text, style = style.copy(textDecoration = TextDecoration.Underline))
    }
}
