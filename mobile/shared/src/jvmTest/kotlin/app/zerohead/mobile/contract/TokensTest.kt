package app.zerohead.mobile.contract

import androidx.compose.ui.graphics.Color
import app.zerohead.mobile.repo
import app.zerohead.mobile.theme.AshfallDark
import app.zerohead.mobile.theme.AshfallLight
import app.zerohead.mobile.theme.Colors
import app.zerohead.mobile.theme.PhotocopyDark
import app.zerohead.mobile.theme.PhotocopyLight
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every colour of both looks is the one of `design/tokens.css`. */
class TokensTest {
    private val css = repo.resolve("design/tokens.css").readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")

    private fun block(selector: String) = Regex("--([a-z0-9-]+):\\s*(#[0-9a-fA-F]{6}|rgba?\\([^)]*\\));").findAll(css.substringAfter("\n$selector {").substringBefore("\n}")).associate { it.groupValues[1] to it.groupValues[2] }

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

    private fun look(root: String): List<Map<String, String>> = block(root).filterKeys { it != "shade" }.let { dark ->
        listOf(dark, dark + block("$root[data-theme=\"light\"]").filterKeys { it != "shade" })
    }

    private fun named(theme: Colors): Map<String, Color> = buildMap {
        put("page", theme.page)
        put("side", theme.side)
        put("raised", theme.raised)
        put("hover", theme.hover)
        put("current", theme.current)
        put("line", theme.line)
        put("text", theme.text)
        put("text-secondary", theme.textSecondary)
        put("text-muted", theme.textMuted)
        put("water", theme.water)
        put("light", theme.light)
        put("done", theme.done)
        theme.chart.forEachIndexed { i, color -> put("chart-${i + 1}", color) }
        put("action", theme.action)
        put("action-text", theme.actionText)
        put("action-hover", theme.actionHover)
        put("field-line", theme.fieldLine)
        put("sky", theme.sky)
        put("scene-ground", theme.sceneGround)
        put("ground-text", theme.groundText)
        put("ground-muted", theme.groundMuted)
        put("overlay", theme.overlay)
        put("needs-disc", theme.needsDisc)
        put("needs-disc-text", theme.needsDiscText)
    }

    @Test
    fun bothLooksHaveTheTokens() {
        val tokens = look(":root") + look(":root[data-design=\"photocopy\"]")
        for ((at, theme) in listOf(AshfallDark, AshfallLight, PhotocopyDark, PhotocopyLight).withIndex()) {
            assertEquals(tokens[at].keys, named(theme).keys, "$at")
            for ((token, colour) in named(theme)) same(color(tokens[at].getValue(token)), colour, "$at: $token")
        }
    }
}
