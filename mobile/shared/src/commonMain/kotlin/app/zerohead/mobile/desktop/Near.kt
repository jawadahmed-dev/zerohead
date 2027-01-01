package app.zerohead.mobile.desktop

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged

private val LocalNear = compositionLocalOf { true }

/** A column that knows whether the mouse is over it, for the buttons in it that are [shyly] there. */
@Composable
internal fun Near(content: @Composable ColumnScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    if (LocalDesk.current == null) Column(Modifier.fillMaxWidth(), content = content)
    else CompositionLocalProvider(LocalNear provides over) { Column(Modifier.fillMaxWidth().hoverable(source), content = content) }
}

/** Whether the mouse is over the [Near] that this stands in. */
internal val nearby: Boolean @Composable get() = LocalNear.current

/** Seen only while the mouse is near, it has the focus or what it opened is [open]. On a phone always. */
@Composable
internal fun Modifier.shyly(open: Boolean): Modifier {
    if (LocalDesk.current == null) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }.alpha(if (LocalNear.current || focused || open) 1f else 0f)
}
