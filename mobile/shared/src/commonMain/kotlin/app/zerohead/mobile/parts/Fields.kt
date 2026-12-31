package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.theme.Zh

/** Inside a dialog fields have no box, and buttons a stronger line. */
val LocalInTicket = staticCompositionLocalOf { false }

/** A row of dots, as every leader, tear and field line of a ticket is drawn. */
internal fun DrawScope.dots(color: Color, y: Float, radius: Dp, every: Dp, from: Float = 0f, to: Float = size.width) {
    val step = every.toPx()
    val r = radius.toPx()
    var x = from + step / 2
    while (x <= to - r) {
        drawCircle(color, r, Offset(x, y))
        x += step
    }
}

/** A field with its name, a hint under it, or what is wrong with it (`Field` in `ui.tsx`). */
@Composable
fun Field(
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ticket = LocalInTicket.current
    val colors = Zh.colors
    Column(modifier.fillMaxWidth().padding(top = if (ticket) 14.dp else 0.dp), Arrangement.spacedBy(if (ticket) 0.dp else 6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            // The field itself carries this name for a screen reader.
            Text(
                label, Modifier.weight(1f, fill = false).semantics { hideFromAccessibility() },
                if (ticket) Zh.type.small else Zh.type.cardTitle.copy(fontWeight = Zh.type.button.fontWeight),
                if (ticket) colors.textMuted else colors.text,
            )
            action?.invoke()
        }
        content()
        if (error != null) Trouble(error, Modifier.padding(top = if (ticket) 5.dp else 0.dp))
        else if (hint != null) Note(hint, Modifier.padding(top = if (ticket) 5.dp else 0.dp))
    }
}

/** What is typed. [label] is its name for a screen reader, usually the [Field]'s. */
@Composable
fun Input(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    /** More than one: it starts with these and grows with what is written, up to a height. */
    rows: Int = 1,
    mono: Boolean = false,
    problem: String? = null,
    options: KeyboardOptions = KeyboardOptions.Default,
    /** What the keyboard's own button does. */
    onGo: (() -> Unit)? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val ticket = LocalInTicket.current
    val colors = Zh.colors
    val base = when {
        mono -> Zh.type.code.copy(fontSize = 16.sp)
        ticket -> Zh.type.field.copy(fontSize = 17.sp)
        else -> Zh.type.field
    }
    val style = if (ticket && rows > 1) base.copy(lineHeight = 30.sp) else base
    // Without an action of its own, Compose never tells anybody that Enter was pressed.
    val keyboard = if (onGo != null && options.imeAction in setOf(ImeAction.Default, ImeAction.Unspecified)) options.copy(imeAction = ImeAction.Go) else options
    Entry(
        value, onValue,
        modifier.fillMaxWidth().semantics {
            contentDescription = label
            problem?.let { error(it) }
        },
        style, if (rows == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(rows), interactions, enabled, readOnly = false, keyboard, onGo,
    ) { inner ->
        FieldBox(focused, enabled, ticket, rows > 1) {
            if (value.isEmpty() && placeholder != null) {
                Text(placeholder, Modifier.semantics { hideFromAccessibility() }, style, colors.textMuted, maxLines = if (rows == 1) 1 else Int.MAX_VALUE)
            }
            inner()
        }
    }
}

/** A password. Its text is never saved to the phone's storage: keep [state] with `remember`. */
@Composable
fun PasswordInput(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    go: ImeAction = ImeAction.Go,
    onGo: () -> Unit,
) {
    // Never written down, so an update waits for it.
    HoldRestart { state.text.isNotEmpty() }
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val ticket = LocalInTicket.current
    val colors = Zh.colors
    BasicSecureTextField(
        state = state,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        enabled = enabled,
        textStyle = Zh.type.field.copy(color = colors.text),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = go),
        onKeyboardAction = { onGo() },
        interactionSource = interactions,
        cursorBrush = SolidColor(colors.text),
        decorator = { inner -> FieldBox(focused, enabled, ticket, false) { inner() } },
    )
}

@Composable
private fun FieldBox(focused: Boolean, enabled: Boolean, ticket: Boolean, long: Boolean, content: @Composable () -> Unit) {
    val colors = Zh.colors
    val dim = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f)
    if (ticket) {
        Box(
            dim.drawBehind {
                if (long) {
                    // A line under every row of text.
                    val row = 30.sp.toPx()
                    var y = row * 28 / 30
                    while (y < size.height) {
                        dots(colors.fieldLine, y, 1.1.dp, 6.dp)
                        y += row
                    }
                } else if (!focused) {
                    dots(colors.fieldLine, size.height - 1.5.dp.toPx(), 1.1.dp, 6.dp)
                }
                if (focused) drawRect(colors.text, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx()))
            }.then(if (long) Modifier.heightIn(min = 60.dp, max = 240.dp) else Modifier.heightIn(min = Finger).padding(top = 11.dp, bottom = 5.dp)),
            if (long) Alignment.TopStart else Alignment.CenterStart,
        ) { content() }
    } else {
        Box(
            dim.background(colors.raised, CardShape)
                .border(if (focused) 2.dp else 1.dp, if (focused) colors.text else colors.fieldLine, CardShape)
                .heightIn(min = Finger, max = 260.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            if (long) Alignment.TopStart else Alignment.CenterStart,
        ) { content() }
    }
}
