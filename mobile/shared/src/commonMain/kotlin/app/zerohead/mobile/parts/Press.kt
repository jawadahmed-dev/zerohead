package app.zerohead.mobile.parts

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.launch

/** A corner of [radius]. Photocopy has none. */
@Composable
fun corner(radius: Dp): Shape = if (Zh.look.printed) RectangleShape else RoundedCornerShape(radius)

/** Controls: buttons, nav items, filters (`--rounded-control`). */
val ControlShape: Shape @Composable get() = corner(8.dp)
val CardShape: Shape @Composable get() = corner(12.dp)
val InputShape: Shape @Composable get() = corner(10.dp)

/** The landscape and what stands under it (`--rounded-scene`). */
val SceneShape: Shape @Composable get() = corner(14.dp)

/** The smallest thing a finger is asked to hit. A mouse is more exact. */
val Finger: Dp @Composable get() = if (Zh.desk) 34.dp else 44.dp

/** Something that is pressed. Every one says what it is ([role]) and, without words of its own, its [label]. */
@Composable
fun Modifier.press(
    role: Role = Role.Button,
    enabled: Boolean = true,
    shape: Shape = ControlShape,
    label: String? = null,
    onClick: () -> Unit,
): Modifier = clip(shape).then(if (Zh.desk && enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
    .clickable(enabled = enabled, onClickLabel = label, role = role, onClick = onClick)

/** A press fills the thing with the hover colour, and a keyboard's focus draws a line around it. */
@Stable
class PressIndication(private val fill: Color, private val ring: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, fill, ring)

    override fun equals(other: Any?) = other is PressIndication && other.fill == fill && other.ring == ring

    override fun hashCode() = 31 * fill.hashCode() + ring.hashCode()

    private class Node(private val source: InteractionSource, private val fill: Color, private val ring: Color) :
        Modifier.Node(), DrawModifierNode {
        private var pressed by mutableStateOf(0)
        private var hovered by mutableStateOf(0)
        private var focused by mutableStateOf(0)

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> pressed++
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressed--
                        is HoverInteraction.Enter -> hovered++
                        is HoverInteraction.Exit -> hovered--
                        is FocusInteraction.Focus -> focused++
                        is FocusInteraction.Unfocus -> focused--
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            if (pressed > 0 || hovered > 0) drawRect(fill)
            drawContent()
            if (focused > 0) {
                val wide = 2.dp.toPx()
                drawRoundRect(
                    ring, Offset(wide / 2, wide / 2), Size(size.width - wide, size.height - wide),
                    CornerRadius(6.dp.toPx()), Stroke(wide),
                )
            }
        }
    }
}
