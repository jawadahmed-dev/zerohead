package app.zerohead.desktop

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import app.zerohead.mobile.platform.SettingsStore
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import kotlin.math.roundToInt

private const val PLACE = "zerohead.window"
internal const val LEAST_WIDTH = 640
internal const val LEAST_HEIGHT = 480

/** Where the window was, as "x y width height", with "max" after it when it filled the screen. */
internal fun readPlace(settings: SettingsStore, screens: List<Rectangle> = screens()): WindowState {
    val said = settings.get(PLACE)?.split(' ').orEmpty()
    val numbers = said.take(4).mapNotNull { it.toIntOrNull() }
    val usual = DpSize(1280.dp, 820.dp)
    if (numbers.size < 4) return WindowState(position = WindowPosition(Alignment.Center), size = fit(usual, screens))
    val (x, y, width, height) = numbers
    val size = DpSize(width.coerceAtLeast(LEAST_WIDTH).dp, height.coerceAtLeast(LEAST_HEIGHT).dp)
    // The screen it was on may be gone. Its top has to be somewhere it can be taken hold of.
    val top = Rectangle(x + 40, y, (width - 80).coerceAtLeast(1), 30)
    val there = screens.any { screen -> screen.intersection(top).let { it.width >= 80 && it.height >= 20 } }
    return WindowState(
        if ("max" in said) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = if (there) WindowPosition(x.dp, y.dp) else WindowPosition(Alignment.Center), size = fit(size, screens),
    )
}

internal fun keepPlace(settings: SettingsStore, state: WindowState) {
    val before = settings.get(PLACE)
    if (state.placement != WindowPlacement.Floating) {
        // Its size on the way back stays.
        settings.set(PLACE, before?.removeSuffix(" max")?.plus(" max") ?: "0 0 1280 820 max")
        return
    }
    val at = state.position as? WindowPosition.Absolute ?: return
    settings.set(PLACE, listOf(at.x, at.y, state.size.width, state.size.height).joinToString(" ") { it.value.roundToInt().toString() })
}

private fun fit(size: DpSize, screens: List<Rectangle>): DpSize {
    val widest = screens.maxOfOrNull { it.width } ?: return size
    val highest = screens.maxOf { it.height }
    return DpSize(minOf(size.width, widest.dp), minOf(size.height, highest.dp))
}

private fun screens() = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
