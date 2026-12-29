package app.zerohead.desktop

import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread

/** The app is open once for each user. A second start brings the first one to the front and ends. */
internal class OneWindow private constructor(private val lock: FileLock, private val socket: Path) {
    /** Calls [show] for every later start, with the link it was given. Without a socket they only end. */
    fun listen(show: (link: String?) -> Unit) {
        val _ = runCatching {
            Files.deleteIfExists(socket)
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(socket))
            thread(name = "one window", isDaemon = true) {
                while (server.isOpen) {
                    val _ = runCatching { server.accept().use { show(it.words()) } }
                }
            }
        }
    }

    fun close() {
        val _ = runCatching { Files.deleteIfExists(socket) }
        val _ = runCatching { lock.channel().close() }
    }

    private fun SocketChannel.words(): String? {
        val said = ByteBuffer.allocate(MOST)
        while (said.hasRemaining()) if (read(said) < 0) break
        return String(said.array(), 0, said.position()).ifEmpty { null }
    }

    companion object {
        /** Longer than any place in the app. */
        private const val MOST = 512

        /** Null when it is open already. Then the open one was told. */
        fun take(folder: Path, link: String? = null): OneWindow? {
            // The system lets go of the lock when the program ends, also when it was killed.
            val file = FileChannel.open(folder.resolve("open.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try {
                file.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            }
            val socket = folder.resolve("open.sock")
            if (lock != null) return OneWindow(lock, socket)
            file.close()
            val _ = runCatching { SocketChannel.open(UnixDomainSocketAddress.of(socket)).use { it.write(ByteBuffer.wrap(link.orEmpty().encodeToByteArray())) } }
            return null
        }
    }
}
