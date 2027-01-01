package app.zerohead.mobile.screens.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.lib.AgentLine
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.SceneShape
import app.zerohead.mobile.parts.mountains
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.grain
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Ink
import app.zerohead.mobile.theme.Zh
import org.jetbrains.compose.resources.imageResource
import kotlin.math.roundToInt

/** Who stands in the landscape. More than these are one press away. */
private const val SHOWN = 6

/** The ground holds a name and a line under it, also in large letters. */
@Composable
private fun groundHeight() = with(LocalDensity.current) { 22.dp + 38.sp.toDp() }

/** Those who wait for the owner stand first, then those at work, and each keeps its place after that. */
internal fun onStage(agents: List<Agent>, lines: Map<String, AgentLine>): List<Agent> = agents.sortedBy {
    val line = lines[it.id]
    if (line?.needsYou == true) 0 else if (line?.ring == Ring.WORKING) 1 else 2
}

/**
 * The top of Today: the team in the landscape, each doing what it does now. The sun is up while
 * something needs the owner, and the [words] always say the same. Names stand on the ground, never on
 * the hills.
 */
@Composable
internal fun Scene(sun: Boolean, team: List<Agent>, lines: Map<String, AgentLine>, onAgent: (Agent) -> Unit, onMore: () -> Unit, words: @Composable ColumnScope.() -> Unit) {
    val cast = onStage(team, lines)
    val colors = Zh.colors
    val printed = Zh.look.printed
    val art = imageResource(mountains(Zh.look))
    val noise = imageResource(Res.drawable.grain)
    val grain = remember(noise) { ShaderBrush(ImageShader(noise, TileMode.Repeated, TileMode.Repeated)) }
    val up by animateFloatAsState(if (sun) 0f else 1.3f, if (Zh.still) snap() else tween(900, easing = Ease), label = "sun")
    val groundHeight = groundHeight()
    val desk = Zh.desk
    Box(Modifier.fillMaxWidth().then(if (desk) Modifier.clip(SceneShape) else Modifier)) {
        Canvas(Modifier.matchParentSize().clipToBounds()) {
            drawRect(if (printed) SolidColor(colors.sky) else Brush.verticalGradient(listOf(lerp(colors.sky, colors.page, 0.78f), colors.sky)))
            drawRect(grain, alpha = 0.55f)
            if (printed) dots(lerp(colors.sky, colors.text, 0.17f), Rect(Offset.Zero, size), 5.dp.toPx(), 0.8.dp.toPx())
            val ground = groundHeight.toPx()
            val bottom = size.height - ground + 26.dp.toPx()
            // The hills keep their height however many words stand over them.
            val height = minOf(size.height, (if (desk) 330.dp else 250.dp).toPx())
            val width = height * 1800 / 876
            val left = size.width + (if (desk) 6.dp else 64.dp).toPx() - width
            val top = bottom - height
            val radius = width * 0.072f
            val middle = Offset(left + width * 0.722f + radius, top + height * 0.134f + radius + 2 * radius * up)
            // Printed it is dots that touch. In the ash it glows while it is up.
            if (printed) clipPath(Path().apply { addOval(Rect(middle, radius)) }) {
                dots(colors.needsDisc, Rect(middle, radius), 4.dp.toPx(), 2.3.dp.toPx())
            } else {
                val glow = Brush.radialGradient(listOf(colors.needsDisc.copy(alpha = 0.34f * (1 - up / 1.3f)), Color.Transparent), middle, radius * 4.5f)
                drawCircle(glow, radius * 4.5f, middle)
                drawCircle(colors.needsDisc, radius, middle)
            }
            val to = IntSize(width.roundToInt(), height.roundToInt())
            drawImage(art, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = to, filterQuality = FilterQuality.Medium)
            // The same ridge the other way round, so that the valley is as wide as the phone.
            scale(-1f, 1f, Offset(left + 0.5f, 0f)) {
                drawImage(art, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = to, filterQuality = FilterQuality.Medium)
            }
            drawRect(colors.sceneGround, Offset(0f, size.height - ground), Size(size.width, ground))
        }
        Column(Modifier.fillMaxWidth().heightIn(min = if (desk) 330.dp else 236.dp), Arrangement.SpaceBetween) {
            Column(if (desk) Modifier.padding(start = 30.dp, end = 30.dp, top = 24.dp) else Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), content = words)
            if (desk) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).semantics { contentDescription = "Your team now" }, Arrangement.SpaceEvenly, Alignment.Bottom) {
                for (agent in cast.take(SHOWN)) Actor(agent, lines[agent.id], Modifier.weight(1f, fill = false), 88.dp, 210.dp) { onAgent(agent) }
                if (cast.size > SHOWN) MoreOfThem(cast.size - SHOWN, onMore)
            } else if (team.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 4.dp).semantics { contentDescription = "Your team now" },
                Arrangement.spacedBy(8.dp),
                Alignment.Bottom,
            ) {
                for (agent in cast.take(SHOWN)) Actor(agent, lines[agent.id]) { onAgent(agent) }
                if (cast.size > SHOWN) MoreOfThem(cast.size - SHOWN, onMore)
            }
        }
    }
}

internal fun DrawScope.dots(color: Color, within: Rect, apart: Float, radius: Float) {
    var y = within.top
    while (y <= within.bottom) {
        var x = within.left
        while (x <= within.right) {
            drawCircle(color, radius, Offset(x, y))
            x += apart
        }
        y += apart
    }
}

@Composable
private fun MoreOfThem(count: Int, onMore: () -> Unit) = Box(Modifier.press(onClick = onMore).widthIn(min = Finger).heightIn(min = 60.dp).padding(horizontal = 10.dp), Alignment.Center) {
    Text("$count more", style = Zh.type.button, color = Zh.colors.groundText)
}

@Composable
private fun Actor(agent: Agent, line: AgentLine?, modifier: Modifier = Modifier, size: Dp = 58.dp, most: Dp = 118.dp, onClick: () -> Unit) = Ink(Zh.colors.groundText) {
    Column(
        // What it says and holds stands beside it, so a large one needs room to its sides too.
        modifier.press(onClick = onClick).widthIn(min = maxOf(88.dp, size * 1.5f), max = maxOf(most, size * 1.5f)).semantics(mergeDescendants = true) { contentDescription = "${agent.name}: ${line?.text.orEmpty()}" }
            // Ears and what it holds go over its place, and a press cuts at the edge.
            .padding(top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AgentFace(agent.id, agent.name, ring = line?.ring, size = size)
        // As high as the ground, so that both lines stand on it.
        Column(Modifier.height(groundHeight()).padding(top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(agent.name, style = Zh.type.cardTitle.copy(lineHeight = 20.sp), align = TextAlign.Center, maxLines = 1)
            Text(line?.short.orEmpty(), style = Zh.type.small.copy(lineHeight = 18.sp), color = Zh.colors.groundMuted, align = TextAlign.Center, maxLines = 1)
        }
    }
}
