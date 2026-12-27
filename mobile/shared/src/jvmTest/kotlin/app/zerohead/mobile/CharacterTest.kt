@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.Character
import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.character.Coat
import app.zerohead.mobile.character.Fur
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.character.Moving
import app.zerohead.mobile.character.Pen
import app.zerohead.mobile.character.Scene
import app.zerohead.mobile.character.Shape
import app.zerohead.mobile.character.character
import app.zerohead.mobile.character.lookOf
import app.zerohead.mobile.character.moodIn
import app.zerohead.mobile.character.paintFur
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.model.BotDoing
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotWait
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.Themed
import app.zerohead.mobile.screens.onPhone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

class CharacterTest {
    /** The answers of `lookOf` in `web/src/components/character/look.ts`. */
    @Test
    fun aBotHasTheSameLookAsOnTheWeb() {
        val web = mapOf(
            "a1" to (Shape.CAT to Fur.MOSS), "a2" to (Shape.BEAR to Fur.CORAL), "ada" to (Shape.BUNNY to Fur.HONEY),
            "0198f0a2-7c1e-7d3a-9b44-5f2f8b7f1c10" to (Shape.LOAF to Fur.HONEY), "" to (Shape.CLOUD to Fur.CORAL),
        )
        for ((id, look) in web) assertEquals(CharacterLook(look.first, look.second), lookOf(id), id)
    }

    @Test
    fun whatItActsOut() {
        fun bot(state: String, doing: BotDoing? = null, unread: Long = 0) = botMood(BotRow("a", "Ada", state = state, doing = doing, unread = unread))
        assertEquals(Mood.SEARCH, bot("working", BotDoing("run", step = "searching")))
        assertEquals(Mood.THINK, bot("working", BotDoing("run", step = "from a newer computer")))
        assertEquals(Mood.ASK, bot("working", BotDoing("run", asking = true)))
        assertEquals(Mood.BROKE, bot("held", BotDoing("waits", wait = BotWait("budget_reached"))))
        assertEquals(Mood.TIRED, bot("held", BotDoing("waits", wait = BotWait("usage_full"))))
        assertEquals(Mood.DONE, bot("idle", unread = 1))
        assertEquals(Mood.NEEDS, moodIn(Ring.YOU, Mood.READ))
        assertEquals(Mood.READ, moodIn(Ring.WORKING, Mood.READ))
        assertEquals(Mood.BUILD, moodIn(Ring.WORKING, Mood.IDLE))
        assertEquals(Mood.IDLE, moodIn(null, Mood.READ))
    }

    @Test
    fun allOfThem() = onPhone(width = 700, height = 900, content = {
        Themed(TestLook.CLASSIC_DARK) {
            Column {
                Text("Every body, colour and mood")
                Mood.entries.chunked(5).forEachIndexed { row, moods ->
                    Row { moods.forEachIndexed { at, mood -> Character(CharacterLook(Shape.entries[(row * 5 + at) % 8], Fur.entries[(row * 5 + at) % 10]), Modifier.size(136.dp), mood) } }
                }
                Row { Shape.entries.forEach { Character(CharacterLook(it, Fur.entries[it.ordinal]), Modifier.size(41.dp), Mood.IDLE, small = true) } }
            }
        }
    }) { picture("characters") }

    /** What one fur and one picture cost here, drawn without a graphics chip. The numbers are printed, and only something far off fails. */
    @Test
    fun whatItCosts() = onPhone(content = {}) {
        for (px in listOf(82, 256)) {
            repeat(3) { paintFur(Shape.BEAR, Fur.SKY, px) }
            val body = measureTime { repeat(10) { paintFur(Shape.BEAR, Fur.SKY, px) } } / 10
            val paw = measureTime { repeat(10) { paintFur(null, Fur.SKY, px) } } / 10
            val coat = Coat(paintFur(Shape.BEAR, Fur.SKY, px), paintFur(null, Fur.SKY, px))
            val pen = Pen().apply { canvas = Canvas(ImageBitmap(px, px)) }
            val moving = Moving(Mood.WRITE, 0f)
            fun frame(at: Int) {
                moving.step(Mood.WRITE, at / 32f, 1 / 32f)
                pen.character(Scene(CharacterLook(Shape.BEAR, Fur.SKY), Mood.WRITE, moving.pose, at / 32f, false, 1f, false, Color.White), coat, px.toFloat()) { _, _, _, _, _ -> }
            }
            repeat(500, ::frame)
            val frames = measureTime { repeat(1000, ::frame) } / 1000
            println("character $px px: body $body, paw $paw, one frame $frames")
            assertTrue(frames.inWholeMilliseconds < 25, "one frame took $frames")
        }
    }
}
