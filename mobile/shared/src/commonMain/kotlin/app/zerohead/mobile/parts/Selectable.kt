package app.zerohead.mobile.parts

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import app.zerohead.mobile.theme.Zh

/**
 * Words that can be selected and copied. **Use this and never `SelectionContainer`**, which is a stop
 * of its own for Tab that nobody can see. Here only the mouse gives it the focus, which copying needs.
 */
@Composable
fun Selectable(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!Zh.desk) return SelectionContainer(modifier, content)
    val input = LocalInputModeManager.current
    var has by remember { mutableStateOf(false) }
    SelectionContainer(modifier.onFocusChanged { has = it.isFocused }.focusProperties { canFocus = has || input.inputMode == InputMode.Touch }, content)
}
