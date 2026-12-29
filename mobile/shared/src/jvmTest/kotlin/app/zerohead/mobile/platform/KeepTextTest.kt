package app.zerohead.mobile.platform

import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.runBlocking

class KeepTextTest {
    @Test
    fun aCopiedCodeGoesByItselfAndNothingElseDoes() = runBlocking {
        val clipboard = Clipboard("test")
        fun now() = clipboard.getContents(null).getTransferData(DataFlavor.stringFlavor)
        val first = copyFor(20.milliseconds, clipboard, "the code")
        assertEquals("the code", now())
        first.join()
        assertEquals("", now())
        val second = copyFor(20.milliseconds, clipboard, "the code")
        clipboard.setContents(StringSelection("something else"), null)
        second.join()
        assertEquals("something else", now())
    }

    /** Another user of the computer cannot read a recovery code that was saved, also not where a file was before. */
    @Test
    fun aSavedCodeIsForThisUserOnly() {
        val folder = Files.createTempDirectory("keep-text")
        if (!Files.getFileStore(folder).supportsFileAttributeView("posix")) return
        val new = folder.resolve("new.txt")
        val old = folder.resolve("old.txt").also { Files.writeString(it, "something that is longer than the new words") }
        Files.setPosixFilePermissions(old, PosixFilePermissions.fromString("rw-r--r--"))
        for (file in listOf(new, old)) {
            writePrivate(file, "the code")
            assertEquals("the code", Files.readString(file))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        }
    }
}
