package app.zerohead.mobile.desktop

import app.zerohead.mobile.platform.BrowserSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Signing in with Google in the person's browser, which comes back to a port of this computer that only
 * listens for it (PROTOCOL.md §16). What comes back is worth nothing without the secret that never left
 * the app, so another program that sees it or sends something of its own gains nothing.
 */
class LoopbackSignIn internal constructor(private val open: (String) -> Unit, private val limit: Duration) : BrowserSignIn {
    constructor() : this(::openInBrowser, 10.minutes)

    @Volatile
    private var listening: ServerSocket? = null

    override val stop: () -> Unit = { listening?.close() }

    override suspend fun ask(address: (to: String) -> String): String? {
        listening?.close()
        return withContext(Dispatchers.IO) {
            ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { socket ->
                listening = socket
                coroutineScope {
                    // Waiting for a connection cannot be interrupted, and closing the socket ends it.
                    val ends = launch { try { kotlinx.coroutines.awaitCancellation() } finally { socket.close() } }
                    try {
                        open(address("to=desktop&port=${socket.localPort}"))
                        runInterruptible { wait(socket) }
                    } finally {
                        ends.cancel()
                    }
                }
            }
        }
    }

    /** Null when it was stopped or took too long. */
    private fun wait(socket: ServerSocket): String? {
        val since = TimeSource.Monotonic.markNow()
        while (true) {
            val left = limit - since.elapsedNow()
            if (!left.isPositive()) return null
            socket.soTimeout = left.inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
            val visitor = try {
                socket.accept()
            } catch (_: SocketTimeoutException) {
                return null
            } catch (_: IOException) {
                return null
            }
            val path = visitor.use { runCatching { answer(it) }.getOrNull() } ?: continue
            return "http://127.0.0.1:${socket.localPort}$path"
        }
    }

    /** The way back, or null for anything else that a browser or a program asks for. */
    private fun answer(visitor: Socket): String? {
        visitor.soTimeout = 5_000
        val input = visitor.getInputStream()
        val line = StringBuilder()
        while (line.length < MOST) {
            val byte = input.read()
            if (byte < 0 || byte == '\n'.code) break
            line.append(byte.toChar())
        }
        val words = line.trim().split(' ')
        val path = words.getOrNull(1)?.takeIf { words[0] == "GET" && it.startsWith("$BACK?") }
        // Read to the end of what was asked, or the browser may show an error instead of the page.
        var ends = 0
        repeat(MOST) {
            if (ends < 2 && input.available() > 0) when (input.read()) {
                '\n'.code -> ends++
                '\r'.code -> Unit
                else -> ends = 0
            }
        }
        val page = if (path != null) DONE else "Nothing is here."
        val body = "<!doctype html><meta charset=\"utf-8\"><title>zerohead</title><p style=\"font: 18px system-ui; margin: 15vh auto; max-width: 28em\">$page</p>".encodeToByteArray()
        visitor.getOutputStream().run {
            write("HTTP/1.1 ${if (path != null) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n".encodeToByteArray())
            write(body)
            flush()
        }
        return path
    }

    private companion object {
        const val BACK = "/signed-in"
        const val MOST = 8 * 1024
        const val DONE = "Go back to zerohead. You can close this page."
    }
}
