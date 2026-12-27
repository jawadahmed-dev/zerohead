package app.zerohead.mobile.character

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.theme.Zh

/** How a bot looks, and what it acts out now. */
data class CastMember(val look: CharacterLook, val mood: Mood)

fun castOf(bots: List<BotRow>): Map<String, CastMember> = bots.associate { it.agentId to CastMember(CharacterLook.of(it.look, it.agentId), botMood(it)) }

/** Filled once by the shell, so that a bot looks the same on every screen. */
val LocalCast = compositionLocalOf<Map<String, CastMember>> { emptyMap() }

/** What a row says of its agent wins over what the bot does elsewhere. */
internal fun moodIn(ring: Ring?, known: Mood?): Mood = when (ring) {
    Ring.YOU -> if (known == Mood.BROKE || known == Mood.FAILED) known else Mood.NEEDS
    Ring.WORKING -> if (known?.working == true) known else Mood.BUILD
    null -> if (known != null && !known.working && known != Mood.NEEDS) known else Mood.IDLE
}

/**
 * An agent's face: its character, acting out what it does. The state is always said in words next to
 * it, so a screen reader does not hear of the face. Without an [id], for a team or somebody who is
 * not known any more, it is a circle with an initial.
 */
@Composable
fun AgentFace(
    id: String?,
    name: String,
    modifier: Modifier = Modifier,
    ring: Ring? = null,
    /** What it acts out, where the screen knows better. */
    mood: Mood? = null,
    look: CharacterLook? = null,
    size: Dp = 26.dp,
) {
    if (id == null) {
        Box(modifier.size(size).background(Zh.colors.raised, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
            Text(
                name.trim().firstOrNull()?.uppercase() ?: "?",
                style = Zh.type.small.copy(fontSize = 12.sp, fontWeight = FontWeight(700)), color = Zh.colors.textSecondary,
            )
        }
        return
    }
    val known = LocalCast.current[id]
    // Larger than its place: ears, a hop and what it holds go over the edge, and the body fills it.
    Box(modifier.size(size), Alignment.Center) {
        Character(look ?: known?.look ?: lookOf(id), Modifier.requiredSize(size * 1.56f), mood ?: moodIn(ring, known?.mood), small = true)
    }
}
