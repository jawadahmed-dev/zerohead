package app.zerohead.desktop

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.io.File

/**
 * For `scripts/desktop-start.py`: writes how long the window's thread was held each time, as "end in
 * milliseconds since 1970, milliseconds held". All of the app is composed, laid out and drawn there, so that is
 * what somebody feels as a stutter. Only with `-Dzerohead.held=<file>`.
 */
internal fun writeHeld() {
    val file = System.getProperty("zerohead.held") ?: return
    val out = File(file).bufferedWriter()
    Toolkit.getDefaultToolkit().systemEventQueue.push(object : EventQueue() {
        private var last = 0L

        override fun dispatchEvent(event: AWTEvent) {
            val begin = System.nanoTime()
            super.dispatchEvent(event)
            val end = System.nanoTime()
            // Below that nothing was drawn.
            if (end - begin > 1_000_000) out.write("${System.currentTimeMillis()} ${(end - begin) / 10_000 / 100.0}\n")
            if (end - last > 500_000_000) {
                last = end
                out.flush()
            }
        }
    })
}
