package app.zerohead.desktop

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.awt.ComposeWindow
import java.awt.Component
import java.awt.Container
import org.jetbrains.skiko.SkiaLayer

/** Cards that are only a program: Windows' own, and the ones of Linux and of browsers. */
private val PROGRAMS = listOf("Basic Render", "Basic Display", "GDI Generic", "llvmpipe", "softpipe", "swrast", "SwiftShader")

/** Whether the processor draws in place of a graphics card, by what the drawing library says of itself. */
internal fun isSlow(api: String, info: String): Boolean = api.startsWith("SOFTWARE") || PROGRAMS.any { info.contains(it, ignoreCase = true) }

private fun Component.layer(): SkiaLayer? = this as? SkiaLayer ?: (this as? Container)?.components?.firstNotNullOfOrNull { it.layer() }

/** Tells [found] now, and again when the drawing library had to choose another way: often only after its first try. */
internal suspend fun ComposeWindow.watchDrawing(found: (slow: Boolean) -> Unit) {
    val look = {
        val info = runCatching { layer()?.renderInfo }.getOrNull().orEmpty()
        if (System.getProperty("zerohead.held") != null) println("drawn by $renderApi: ${info.lines().joinToString(" ")}")
        found(isSlow(renderApi.name, info))
    }
    onRenderApiChanged(look)
    // The card has a name once there was a picture.
    repeat(3) { withFrameNanos {} }
    look()
}
