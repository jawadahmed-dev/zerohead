package app.zerohead.mobile.removal

import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * `zerohead --remove`: the uninstaller of Windows starts it and waits for its end. The question is
 * asked in the window that is open, which can be another process. So the two agree on a file, and the
 * exit code says whether the app may be taken away.
 */
object RemoveCall {
    const val ARGUMENT = "--remove"

    /** What the open app is told in place of a link. A link starts with "/", so none can say this. */
    const val WORD = "remove"

    const val REMOVED = 0

    /** zerohead stays, and so does the app. */
    const val KEPT = 3
    private const val FILE = "remove.answer"
    private const val DONE = "removed"

    /** Before anybody is asked, so that an old answer is not taken for the new one. */
    fun clear(folder: Path) {
        val _ = runCatching { Files.deleteIfExists(folder.resolve(FILE)) }
    }

    fun answer(folder: Path, removed: Boolean) {
        val _ = runCatching { Files.writeString(folder.resolve(FILE), if (removed) DONE else "kept") }
    }

    /**
     * Waits until the open app answered, and after a yes until it is closed, because its files are
     * deleted next. When it ends without an answer, nothing was removed.
     */
    fun wait(folder: Path, open: () -> Boolean = { isOpen(folder) }, pause: () -> Unit = { Thread.sleep(300) }): Int {
        while (true) {
            // Asked in this order: an app that answers and ends in between is not missed.
            val alive = open()
            val said = runCatching { Files.readString(folder.resolve(FILE)) }.getOrNull()?.trim()
            when {
                said == DONE && !alive -> return REMOVED.also { clear(folder) }
                said != null && said != DONE -> return KEPT.also { clear(folder) }
                said == null && !alive -> return KEPT
            }
            pause()
        }
    }

    /** The open app holds this lock until it ends (`OneWindow`). */
    private fun isOpen(folder: Path): Boolean = try {
        FileChannel.open(folder.resolve("open.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { it.tryLock() == null }
    } catch (_: OverlappingFileLockException) {
        true
    } catch (_: java.io.IOException) {
        false
    }
}
