package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.zerohead.mobile.desktop.arrowKeys
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh

/** Under what opened it, or above where there is no room, and never over the edge of the screen. With [at] from that point in it. */
private class Beside(private val end: Boolean, private val gap: Int, private val edge: Int, private val at: IntOffset?) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        if (at != null) return IntOffset(
            (anchorBounds.left + at.x).coerceIn(edge, maxOf(edge, windowSize.width - popupContentSize.width - edge)),
            (anchorBounds.top + at.y).coerceIn(edge, maxOf(edge, windowSize.height - popupContentSize.height - edge)),
        )
        val x = if (end) anchorBounds.right - popupContentSize.width else anchorBounds.left
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (below + popupContentSize.height <= windowSize.height - edge || above < edge) below else above
        return IntOffset(
            x.coerceIn(edge, maxOf(edge, windowSize.width - popupContentSize.width - edge)),
            y.coerceIn(edge, maxOf(edge, windowSize.height - popupContentSize.height - edge)),
        )
    }
}

/**
 * A list over the page (`.menu`). It stands inside the same box as what opened it:
 * `Box { IconButton(…) { open = true }; if (open) Menu(…) { MenuItem(…) } }`.
 */
@Composable
fun Menu(
    title: String,
    onClose: () -> Unit,
    end: Boolean = true,
    minWidth: Dp = 200.dp,
    maxWidth: Dp = 340.dp,
    /** Where the mouse opened it, in that box. */
    at: IntOffset? = null,
    pad: Dp = 6.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val place = with(density) { Beside(end, 8.dp.roundToPx(), 8.dp.roundToPx(), at) }
    Popup(place, onClose, PopupProperties(focusable = true)) {
        Turned(false) {
            val colors = Zh.colors
            Column(
                Modifier.arrowKeys().width(IntrinsicSize.Max).widthIn(min = minWidth, max = maxWidth).heightIn(max = 640.dp).clip(CardShape)
                    .background(colors.raised).border(1.dp, if (LocalInTicket.current) colors.fieldLine else colors.line, CardShape)
                    .verticalScroll(rememberScrollState()).padding(pad).semantics { paneTitle = title },
                content = content,
            )
        }
    }
}

/** [current] is the one that is chosen or on the screen. [check] marks it with a tick too. */
@Composable
fun MenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    current: Boolean = false,
    check: Boolean = false,
    note: String? = null,
    enabled: Boolean = true,
    role: Role = Role.Button,
) {
    val colors = Zh.colors
    Row(
        Modifier.fillMaxWidth().press(role, enabled, onClick = onClick).semantics { if (current) selected = true }
            .heightIn(min = Finger).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, color = colors.textMuted)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(if (current) 600 else 400)),
                color = if (!enabled) colors.textMuted else if (current) colors.text else colors.textSecondary,
            )
            if (note != null) Note(note)
        }
        if (check) {
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width(15.dp)) { if (current) Icon(Lucide.Check, size = 15.dp, color = colors.text) }
        }
    }
}

@Composable
fun MenuLabel(text: String) = Text(
    text, Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
    Zh.type.small.copy(fontSize = 12.sp, fontWeight = FontWeight(500)), Zh.colors.textMuted,
)

@Composable
fun MenuLine() = Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Zh.colors.line))
