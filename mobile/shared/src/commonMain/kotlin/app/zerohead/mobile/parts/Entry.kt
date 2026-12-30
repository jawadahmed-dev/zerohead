package app.zerohead.mobile.parts

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import app.zerohead.mobile.desktop.tabLeaves
import app.zerohead.mobile.theme.Zh

/** Text in the phone's own field, given and told as a plain string. */
private class Typed(value: String) {
    val state = TextFieldState(value)

    /** What the owner of the value was told last, or gave. */
    var told = value

    /** Another value from outside. While more was typed since, that comes first and is told next. */
    fun take(value: String) {
        if (value == told || state.text.toString() != told) return
        told = value
        state.setTextAndPlaceCursorAtEnd(value)
    }
}

/** The bare field of [Input] and [WriteBox], which draw what is around it. */
@Composable
internal fun Entry(
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier,
    style: TextStyle,
    lines: TextFieldLineLimits,
    interactions: MutableInteractionSource,
    enabled: Boolean,
    readOnly: Boolean,
    options: KeyboardOptions,
    onGo: (() -> Unit)?,
    /** Where the owner writes, or null while something is selected. */
    onCaret: ((Int?) -> Unit)? = null,
    around: @Composable (inner: @Composable () -> Unit) -> Unit,
) {
    val typed = remember { Typed(value) }
    val current by rememberUpdatedState(value)
    val tell by rememberUpdatedState(onValue)
    LaunchedEffect(typed) {
        snapshotFlow { typed.state.text.toString() }.collect { text ->
            if (text == typed.told) return@collect
            typed.told = text
            tell(text)
            // It may have been refused or changed, such as cut at a length.
            withFrameNanos {}
            typed.take(current)
        }
    }
    LaunchedEffect(typed, value) { typed.take(value) }
    if (onCaret != null) {
        val point by rememberUpdatedState(onCaret)
        LaunchedEffect(typed) { snapshotFlow { typed.state.selection }.collect { point(it.end.takeIf { _ -> it.collapsed }) } }
    }
    // Two references to one local function are equal even when they were made with other values, so
    // the newest is told apart by what it is, or Enter would do what the first one knew.
    val go = remember { mutableStateOf(onGo, referentialEqualityPolicy()) }
    SideEffect { go.value = onGo }
    val ink = Zh.colors.text
    BasicTextField(
        typed.state, modifier.tabLeaves(), enabled, readOnly,
        textStyle = style.copy(color = ink), keyboardOptions = options, onKeyboardAction = if (onGo == null) null else ({ go.value?.invoke() }),
        lineLimits = lines, interactionSource = interactions, cursorBrush = SolidColor(ink), decorator = { around(it) },
    )
}
