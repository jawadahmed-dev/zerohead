package app.zerohead.mobile.parts

import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.words
import app.zerohead.mobile.desktop.LocalMainKey
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.Tip
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One thing at a time: while a press is under way, another one does nothing. */
@Stable
class Work(private val scope: CoroutineScope, private val say: (Throwable) -> String) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                error = say(problem)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun rememberWork(say: (Throwable) -> String = { it.words() }): Work {
    val scope = rememberCoroutineScope()
    val work = remember(scope) { Work(scope, say) }
    app.zerohead.mobile.desktop.HoldRestart { work.busy }
    return work
}

/** The action the owner most likely wants. At most one on a screen (`.btn-main`). */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val colors = Zh.colors
    ButtonBox(text, modifier, enabled, icon, colors.action, colors.action, colors.actionText, if (LocalInTicket.current) 20.dp else 14.dp, onClick = onClick)
}

/** Any other action (`.btn`). In a dialog its line is stronger. */
@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val colors = Zh.colors
    ButtonBox(text, modifier, enabled, icon, null, if (LocalInTicket.current) colors.fieldLine else colors.line, colors.text, 14.dp, onClick = onClick)
}

/** A small way to something else beside a field, quieter than the actions (`.dock-operator`). */
@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    ButtonBox(text, modifier, enabled, icon, null, Zh.colors.line, Zh.colors.textSecondary, 12.dp, weight = 400, size = 13, onClick = onClick)

/** "Look first", "Cancel": no line around it (`.btn-plain`). */
@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    ButtonBox(text, modifier, enabled, icon, null, null, Zh.colors.textSecondary, 9.dp, weight = 500, onClick = onClick)

enum class ButtonKind { PRIMARY, SECONDARY, GHOST, DANGER }

/**
 * The button of the web's `ui.tsx`, which Settings, Memory, Approvals and the sign-in use. In a
 * dialog it is the matching one of the three above.
 */
@Composable
fun Button(
    text: String,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.SECONDARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Zh.colors
    if (LocalInTicket.current) {
        when (kind) {
            ButtonKind.PRIMARY -> MainButton(text, modifier, enabled, icon, onClick)
            ButtonKind.SECONDARY, ButtonKind.DANGER -> OutlineButton(text, modifier, enabled, icon, onClick)
            ButtonKind.GHOST -> PlainButton(text, modifier, enabled, icon, onClick)
        }
        return
    }
    val (fill, line) = when (kind) {
        ButtonKind.PRIMARY -> colors.action to null
        ButtonKind.SECONDARY -> colors.raised to colors.fieldLine
        ButtonKind.GHOST -> null to null
        ButtonKind.DANGER -> colors.current to colors.text.copy(alpha = 0.35f)
    }
    ButtonBox(
        text, modifier, enabled, icon, fill, line,
        when (kind) {
            ButtonKind.PRIMARY -> colors.actionText
            ButtonKind.GHOST -> colors.textSecondary
            else -> colors.text
        },
        12.dp, weight = 500, size = 14, shape = CardShape, busy = busy, onClick = onClick,
    )
}

@Composable
private fun ButtonBox(
    text: String,
    modifier: Modifier,
    enabled: Boolean,
    icon: ImageVector?,
    fill: Color?,
    line: Color?,
    ink: Color,
    sides: Dp,
    weight: Int = 600,
    size: Int? = null,
    shape: androidx.compose.ui.graphics.Shape = ControlShape,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    LocalMainKey.current?.let { main ->
        SideEffect { main.press = onClick.takeIf { enabled && !busy } }
        DisposableEffect(main) { onDispose { main.press = null } }
    }
    val base = Zh.type.button
    val style: TextStyle = base.copy(fontWeight = FontWeight(weight), fontSize = size?.sp ?: base.fontSize)
    Row(
        modifier.alpha(if (enabled) 1f else 0.5f).clip(shape)
            .then(if (fill != null) Modifier.background(fill) else Modifier)
            .press(enabled = enabled, shape = shape, onClick = onClick)
            .then(if (line != null) Modifier.border(1.dp, line, shape) else Modifier)
            .defaultMinSize(minWidth = Finger, minHeight = Finger).padding(horizontal = sides, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) Spinner(color = ink) else if (icon != null) Icon(icon, size = 16.dp, color = ink)
        Text(text, Modifier.weight(1f, fill = false), style, ink, TextAlign.Center)
    }
}

/** An icon that is pressed. It has no words, so [label] says what it does. */
@Composable
fun IconButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Zh.colors.textMuted,
    size: Dp = 17.dp,
    /** On a computer the key that does the same, said while the mouse rests here. */
    key: Shortcut? = null,
    onClick: () -> Unit,
) {
    val over = if (Zh.desk) remember { MutableInteractionSource() } else null
    Box(
        modifier.alpha(if (enabled) 1f else 0.55f).then(if (over != null) Modifier.hoverable(over) else Modifier)
            .press(enabled = enabled, onClick = onClick).size(Finger).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Icon(icon, size = size, color = color)
        if (over != null) Tip(over, label, key)
    }
}

/** Turns while something is on its way. Still for who asked for less motion: the words say it too. */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 16.dp, color: Color = Zh.ink) {
    if (Zh.still) return Icon(Lucide.Loader2, modifier, size, color)
    if (Zh.desk) {
        // Agents work for hours, and each picture draws the whole window: from one spoke to the next is enough.
        var spoke by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(125)
                withInfiniteAnimationFrameNanos { spoke = (spoke + 1) % 8 }
            }
        }
        return Icon(Lucide.Loader2, modifier.rotate(spoke * 45f), size, color)
    }
    val turning = rememberInfiniteTransition("spinner")
    val angle by turning.animateFloat(0f, 360f, InfiniteRepeatableSpec(tween(1000, easing = LinearEasing)), "angle")
    Icon(Lucide.Loader2, modifier.rotate(angle), size, color)
}

/** A line of 44 dp, or of 34 on a computer, whose content stands in its middle. */
@Composable
fun CenterLine(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.heightIn(min = Finger),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** Buttons beside each other, and under each other where they do not fit. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Actions(modifier: Modifier = Modifier, content: @Composable () -> Unit) = androidx.compose.foundation.layout.FlowRow(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }
