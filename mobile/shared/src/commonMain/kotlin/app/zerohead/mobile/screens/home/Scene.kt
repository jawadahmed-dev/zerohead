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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.lib.AgentLine
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.NightTone
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.ridge_quiet
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Ink
import app.zerohead.mobile.theme.Pine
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
    val night = Zh.look.dark
    val art = imageResource(Res.drawable.ridge_quiet)
    val tone = remember(night) { if (night) ColorFilter.colorMatrix(NightTone) else null }
    val up by animateFloatAsState(if (sun) 0f else 1.3f, if (Zh.still) snap() else tween(900, easing = Ease), label = "sun")
    val groundHeight = groundHeight()
    Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.matchParentSize().clipToBounds()) {
            drawRect(colors.sky)
            val ground = groundHeight.toPx()
            val bottom = size.height - ground + 26.dp.toPx()
            // The hills keep their height however many words stand over them.
            val height = minOf(size.height, 250.dp.toPx())
            val width = height * 1800 / 876
            val left = size.width + 64.dp.toPx() - width
            val top = bottom - height
            val radius = width * 0.072f
            drawCircle(Pine.sun, radius, Offset(left + width * 0.722f + radius, top + height * 0.134f + radius + 2 * radius * up))
            val to = IntSize(width.roundToInt(), height.roundToInt())
            drawImage(art, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = to, colorFilter = tone, filterQuality = FilterQuality.Medium)
            // The same ridge the other way round, so that the valley is as wide as the phone.
            scale(-1f, 1f, Offset(left + 0.5f, 0f)) {
                drawImage(art, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = to, colorFilter = tone, filterQuality = FilterQuality.Medium)
            }
            drawRect(colors.sceneGround, Offset(0f, size.height - ground), Size(size.width, ground))
        }
        Column(Modifier.fillMaxWidth().heightIn(min = 236.dp), Arrangement.SpaceBetween) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), content = words)
            if (team.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 4.dp).semantics { contentDescription = "Your team now" },
                Arrangement.spacedBy(8.dp),
                Alignment.Bottom,
            ) {
                for (agent in cast.take(SHOWN)) Actor(agent, lines[agent.id]) { onAgent(agent) }
                if (cast.size > SHOWN) Box(Modifier.press(onClick = onMore).widthIn(min = Finger).heightIn(min = 60.dp).padding(horizontal = 10.dp), Alignment.Center) {
                    Text("${cast.size - SHOWN} more", style = Zh.type.button, color = Pine.pineText)
                }
            }
        }
    }
}

@Composable
private fun Actor(agent: Agent, line: AgentLine?, onClick: () -> Unit) = Ink(Pine.pineText) {
    Column(
        Modifier.press(onClick = onClick).widthIn(min = 88.dp, max = 118.dp).semantics(mergeDescendants = true) { contentDescription = "${agent.name}: ${line?.text.orEmpty()}" }
            // Ears and what it holds go over its place, and a press cuts at the edge.
            .padding(top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AgentFace(agent.id, agent.name, ring = line?.ring, size = 58.dp)
        // As high as the ground, so that both lines stand on it.
        Column(Modifier.height(groundHeight()).padding(top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(agent.name, style = Zh.type.cardTitle.copy(lineHeight = 20.sp), align = TextAlign.Center, maxLines = 1)
            Text(line?.short.orEmpty(), style = Zh.type.small.copy(lineHeight = 18.sp), color = Pine.pineMuted, align = TextAlign.Center, maxLines = 1)
        }
    }
}
