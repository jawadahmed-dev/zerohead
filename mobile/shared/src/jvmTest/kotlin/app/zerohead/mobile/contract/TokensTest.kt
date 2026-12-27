package app.zerohead.mobile.contract

import androidx.compose.ui.graphics.Color
import app.zerohead.mobile.repo
import app.zerohead.mobile.theme.AlpineDark
import app.zerohead.mobile.theme.AlpineLight
import app.zerohead.mobile.theme.ClassicDark
import app.zerohead.mobile.theme.ClassicLight
import app.zerohead.mobile.theme.Pine
import app.zerohead.mobile.theme.ThemeColors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every colour of all four themes and all four states is the one of `design/tokens.css`. */
class TokensTest {
    private val css = repo.resolve("design/tokens.css").readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")

    private fun block(selector: String) = values(css.substringAfter("\n$selector {").substringBefore("\n}"))

    private fun values(block: String) = Regex("--([a-z-]+):\\s*([^;]+);").findAll(block).associate { it.groupValues[1] to it.groupValues[2].trim() }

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

    private val dark = block(":root")
    private val alpine = block(":root[data-design=\"alpine\"]")

    private val themes = mapOf(
        "classic dark" to (ClassicDark to dark),
        "classic light" to (ClassicLight to dark + block(":root[data-theme=\"light\"]")),
        "alpine dark" to (AlpineDark to dark + alpine),
        "alpine light" to (AlpineLight to dark + alpine + block(":root[data-design=\"alpine\"][data-theme=\"light\"]")),
    )

    private fun named(theme: ThemeColors): Map<String, Color> = buildMap {
        for ((state, surfaces) in listOf("working" to theme.working, "quiet" to theme.quiet, "needs" to theme.needs, "stopped" to theme.stopped)) {
            put("$state-page", surfaces.page)
            put("$state-side", surfaces.side)
            put("$state-raised", surfaces.raised)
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
        put("overlay", theme.overlay)
        put("editorial", theme.editorial)
    }

    @Test
    fun everyThemeHasTheTokens() {
        for ((name, pair) in themes) {
            val (theme, tokens) = pair
            for ((token, colour) in named(theme)) {
                // Classic has no colour of its own for editorial words and uses the amber.
                val value = tokens[token] ?: tokens["light"].takeIf { token == "editorial" }
                same(color(checkNotNull(value) { "$token is not a token" }), colour, "$name: $token")
            }
        }
    }

    @Test
    fun noColourOfTheTokensIsMissingHere() {
        val pine = mapOf(
            "pine" to Pine.pine, "pine-text" to Pine.pineText, "pine-muted" to Pine.pineMuted, "pine-current" to Pine.pineCurrent, "pine-water" to Pine.pineWater,
            "pine-light" to Pine.pineLight, "pine-done" to Pine.pineDone, "pine-sky" to Pine.pineSky, "pine-sky-calm" to Pine.pineSkyCalm, "sun" to Pine.sun,
        )
        val everywhere = Regex("--([a-z-]+):\\s*(#[0-9a-fA-F]{6}|rgba?\\([^)]*\\))").findAll(css).map { it.groupValues[1] to it.groupValues[2] }.toList()
        for ((name, colour) in pine) same(color(everywhere.first { it.first == name }.second), colour, name)
        assertEquals(emptySet(), everywhere.map { it.first }.toSet() - named(ClassicDark).keys - pine.keys)
    }
}
