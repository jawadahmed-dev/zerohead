package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

private class Under(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height - gap) below else anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x.coerceIn(gap, maxOf(gap, windowSize.width - popupContentSize.width - gap)), y.coerceAtLeast(gap))
    }
}

/**
 * Says what an icon does while the mouse rests on it, with its [key]. It stands inside the box it is
 * about. A screen reader hears the same from the icon itself.
 */
@Composable
internal fun Tip(over: InteractionSource, text: String, key: Shortcut? = null) {
    val hovered by over.collectIsHoveredAsState()
    val pressed by over.collectIsPressedAsState()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, pressed) {
        if (hovered && !pressed) {
            delay(550)
            shown = true
        } else shown = false
    }
    if (!shown) return
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Popup(remember(gap) { Under(gap) }) {
        val colors = Zh.colors
        Row(
            Modifier.widthIn(max = 320.dp).background(colors.raised, ControlShape).border(1.dp, colors.line, ControlShape)
                .padding(horizontal = 9.dp, vertical = 5.dp).clearAndSetSemantics {},
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Text(text, Modifier.weight(1f, fill = false), Zh.type.small)
            val keys = LocalDesk.current?.keys
            if (key != null && keys != null) Text(keys.words(key), style = Zh.type.small, color = colors.textMuted)
        }
    }
}
