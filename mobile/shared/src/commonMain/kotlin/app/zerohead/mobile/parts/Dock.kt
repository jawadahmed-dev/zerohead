package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.sendOnEnter
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Zh

/** The bottom of a screen where something is written. It stays while the rest scrolls (`.home-dock`). */
@Composable
fun Dock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(Zh.colors.page).padding(start = LocalSides.current, end = LocalSides.current, bottom = if (Zh.desk) 22.dp else 16.dp), content = content)

/**
 * The box to write in (`.write`). [send] is its button's name. It grows with the text up to six
 * lines. With [enterSends] the keyboard's own button sends, for a title in one line. On a computer
 * Enter always sends, and Shift+Enter starts a new line.
 */
@Composable
fun WriteBox(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    placeholder: String,
    send: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    enterSends: Boolean = false,
    /** Off: what is written cannot be sent as it is. */
    canSend: Boolean = true,
    onCaret: ((Int?) -> Unit)? = null,
    /** Who gets it. Then the words have the whole line, and this and the buttons stand under them. */
    who: (@Composable () -> Unit)? = null,
    /** Other buttons, before the one that sends. */
    actions: (@Composable RowScope.() -> Unit)? = null,
    onSend: () -> Unit,
) {
    val colors = Zh.colors
    val desk = Zh.desk
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val ready = value.isNotBlank() && enabled && canSend && !busy
    val box = modifier.fillMaxWidth().background(colors.raised, InputShape)
        .border(if (focused) 2.dp else 1.dp, if (focused) colors.text else colors.fieldLine, InputShape)

    @Composable
    fun Field(at: Modifier) {
        val style = Zh.type.field
        Entry(
            value, onValue, at.sendOnEnter { if (ready) onSend() }.semantics { contentDescription = label }, style,
            if (enterSends) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = 6), interactions, enabled, readOnly = busy,
            KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (enterSends) ImeAction.Send else ImeAction.Default),
            onGo = { if (ready) onSend() }, onCaret = onCaret,
        ) { inner ->
            Box(Modifier.heightIn(min = Finger).padding(vertical = if (desk) 6.dp else 10.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, Modifier.semantics { hideFromAccessibility() }, style, colors.textMuted, maxLines = 1)
                inner()
            }
        }
    }

    @Composable
    fun RowScope.Buttons() {
        actions?.invoke(this)
        if (busy) {
            Box(Modifier.heightIn(min = Finger).padding(horizontal = 13.dp), Alignment.Center) { Spinner() }
        } else {
            IconButton(Lucide.CornerDownLeft, send, enabled = ready, color = if (ready) colors.text else colors.textMuted, onClick = onSend)
        }
    }

    if (who == null || desk) Row(box.padding(start = if (who == null) 16.dp else 6.dp, end = 6.dp, top = if (desk) 5.dp else 3.dp, bottom = if (desk) 5.dp else 3.dp), verticalAlignment = Alignment.Bottom) {
        who?.invoke()
        Field(Modifier.weight(1f).align(Alignment.CenterVertically).padding(start = if (who == null) 0.dp else 10.dp))
        Buttons()
    } else Column(box.padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 5.dp)) {
        Field(Modifier.fillMaxWidth().padding(horizontal = 10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { who() }
            Buttons()
        }
    }
}
