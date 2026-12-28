package app.zerohead.mobile.contract

import androidx.compose.ui.graphics.Color
import app.zerohead.mobile.repo
import app.zerohead.mobile.theme.CampDark
import app.zerohead.mobile.theme.CampLight
import app.zerohead.mobile.theme.Colors
import app.zerohead.mobile.theme.Pine
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every colour of both themes is the one of `design/tokens.css`. */
class TokensTest {
    private val css = repo.resolve("design/tokens.css").readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")

    private fun block(selector: String) = Regex("--([a-z-]+):\\s*(#[0-9a-fA-F]{6}|rgba?\\([^)]*\\));").findAll(css.substringAfter("\n$selector {").substringBefore("\n}")).associate { it.groupValues[1] to it.groupValues[2] }

    private fun color(value: String): Color = if (value.startsWith("#")) {
        Color(0xFF000000 or value.drop(1).toLong(16))
    } else {
        val (r, g, b, a) = Regex("[\\d.]+").findAll(value).map { it.value.toFloat() }.toList()
        Color(r / 255, g / 255, b / 255, a)
    }

    private fun same(wanted: Color, found: Color, name: String) {
        val far = maxOf(abs(wanted.red - found.red), abs(wanted.green - found.green), abs(wanted.blue - found.blue), abs(wanted.alpha - found.alpha))
        assertTrue(far < 0.004f, "$name is $found and not $wanted")
    }

    private val dark = block(":root[data-design=\"camp\"]")
    private val light = dark + block(":root[data-design=\"camp\"][data-theme=\"light\"]")

    private val states = listOf("working", "quiet", "needs", "stopped")

    private fun named(theme: Colors): Map<String, Color> = buildMap {
        for (state in states) {
            put("$state-page", theme.page)
            put("$state-side", theme.side)
            put("$state-raised", theme.raised)
        }
        put("hover", theme.hover)
        put("current", theme.current)
        put("line", theme.line)
        put("text", theme.text)
        put("text-secondary", theme.textSecondary)
        put("text-muted", theme.textMuted)
        put("water", theme.water)
        put("light", theme.light)
        put("done", theme.done)
        put("action", theme.action)
        put("action-text", theme.actionText)
        put("action-hover", theme.actionHover)
        put("field-line", theme.fieldLine)
        put("sky", theme.sky)
        put("scene-ground", theme.sceneGround)
        put("overlay", theme.overlay)
        put("needs-disc", theme.needsDisc)
        put("needs-disc-text", theme.needsDiscText)
    }

    @Test
    fun bothThemesHaveTheTokens() {
        for ((name, theme, tokens) in listOf(Triple("dark", CampDark, dark), Triple("light", CampLight, light))) {
            assertEquals(tokens.keys, named(theme).keys, name)
            for ((token, colour) in named(theme)) same(color(tokens.getValue(token)), colour, "$name: $token")
        }
    }

    @Test
    fun theLandscapeHasThem() {
        val all = block(":root").toMutableMap()
        for (part in css.split("\n:root {").drop(1)) all += Regex("--([a-z-]+):\\s*(#[0-9a-fA-F]{6});").findAll(part.substringBefore("\n}")).associate { it.groupValues[1] to it.groupValues[2] }
        for ((name, colour) in mapOf("pine-text" to Pine.pineText, "pine-muted" to Pine.pineMuted, "sun" to Pine.sun)) same(color(all.getValue(name)), colour, name)
    }
}
