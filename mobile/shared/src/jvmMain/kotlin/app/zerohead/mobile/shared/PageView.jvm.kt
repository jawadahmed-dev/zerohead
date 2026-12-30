package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.zerohead.mobile.desktop.openInBrowser
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal actual fun PageView(html: String, modifier: Modifier) = Unit

private val pages by lazy { PageServer() }

/** A browser confined by the OS need not be able to read the app's folder. Serve only the
 * most recent documents, by exact random path. No redirects, cookies, files or other routes. */
internal class PageServer : AutoCloseable {
    private val random = SecureRandom()
    private val documents = linkedMapOf<String, ByteArray>()
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val host = "127.0.0.1:${listener.localPort}"
    private val slots = Semaphore(4)
    private val deadlines = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "Page deadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val policy = PAGE_VIEWER.substringAfter("http-equiv=\"Content-Security-Policy\" content=\"").substringBefore('"')
    private val acceptor = thread(name = "Page viewer", isDaemon = true) {
        while (!listener.isClosed) {
            val client = try { listener.accept() } catch (_: IOException) { break }
            if (!slots.tryAcquire()) {
                client.close()
                continue
            }
            val deadline = deadlines.schedule({ client.close() }, 3, TimeUnit.SECONDS)
            thread(name = "Page request", isDaemon = true) {
                try {
                    client.use { reply(it) }
                } catch (_: IOException) {
                    // The reader left, or ran out of time.
                } finally {
                    deadline.cancel(false)
                    slots.release()
                }
            }
        }
    }

    fun add(viewer: String): String {
        val path = "/" + ByteArray(16).also(random::nextBytes).toHexString()
        val bytes = viewer.encodeToByteArray()
        require(bytes.size <= 2 * 1024 * 1024)
        synchronized(documents) {
            check(!listener.isClosed)
            if (documents.size == 12) documents.remove(documents.keys.first())
            documents[path] = bytes
        }
        return "http://$host$path"
    }

    private fun requested(client: Socket): ByteArray? {
        client.soTimeout = 1500
        val input = client.getInputStream().buffered()
        val header = StringBuilder()
        // A browser may include cookies from other loopback apps, independent of port.
        while (header.length < 32 * 1024) {
            val byte = input.read()
            if (byte !in 32..126 && byte != 13 && byte != 10) return null
            header.append(byte.toChar())
            if (header.endsWith("\r\n\r\n")) {
                val lines = header.dropLast(4).split("\r\n")
                val request = Regex("GET (/[a-f0-9]{32}) HTTP/1\\.[01]").matchEntire(lines.first()) ?: return null
                var seenHost = false
                for (line in lines.drop(1)) {
                    if (':' !in line || line.startsWith(' ') || '\r' in line || '\n' in line) return null
                    val name = line.substringBefore(':')
                    if (name.isEmpty() || name != name.trim()) return null
                    when (name.lowercase()) {
                        "host" -> {
                            if (seenHost || line.substringAfter(':').trim() != host) return null
                            seenHost = true
                        }
                        "transfer-encoding", "upgrade" -> return null
                        "content-length" -> if (line.substringAfter(':').trim() != "0") return null
                    }
                }
                return if (seenHost) synchronized(documents) { documents[request.groupValues[1]] } else null
            }
        }
        return null
    }

    private fun reply(client: Socket) {
        val document = try { requested(client) } catch (_: java.net.SocketTimeoutException) { null }
        val headers = listOf(
            if (document == null) "HTTP/1.1 404 Not Found" else "HTTP/1.1 200 OK",
            "Connection: close", "Content-Type: text/html; charset=utf-8", "Content-Length: ${document?.size ?: 0}",
            "Cache-Control: no-store", "X-Content-Type-Options: nosniff", "Referrer-Policy: no-referrer",
            "Cross-Origin-Opener-Policy: same-origin", "Content-Security-Policy: $policy; frame-ancestors 'none'",
        ).joinToString("\r\n", postfix = "\r\n\r\n")
        val out = client.getOutputStream()
        out.write(headers.encodeToByteArray())
        if (document != null) out.write(document)
    }

    override fun close() {
        listener.close()
        acceptor.join()
        deadlines.shutdown()
        synchronized(documents) { documents.clear() }
    }
}

internal actual suspend fun browsePage(html: String) = withContext(Dispatchers.IO) {
    try {
        openInBrowser(pages.add(html))
    } catch (_: Exception) {
        error("Could not open this page in your browser.")
    }
}
