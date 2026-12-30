package app.zerohead.mobile.platform

import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.SystemFlavorMap
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest

class KeepTextTest {
    @Test
    fun aCopiedCodeGoesByItselfAndNothingElseDoes() = runBlocking {
        val clipboard = Clipboard("test")
        fun now() = clipboard.getContents(null).getTransferData(DataFlavor.stringFlavor)
        val code = Copied(clipboard, "the code")
        code.put()
        assertEquals("the code", now())
        code.clearAfter(20.milliseconds)
        assertEquals("", now())
        code.put()
        clipboard.setContents(StringSelection("something else"), null)
        code.clearAfter(20.milliseconds)
        assertEquals("something else", now())
    }

    /** The page says 2 minutes, and that counts from the last time that **Copy** was pressed. */
    @Test
    fun copyingAgainStartsTheTimeAgain() = runTest {
        val clipboard = Clipboard("test")
        fun now() = clipboard.getContents(null).getTransferData(DataFlavor.stringFlavor)
        val copying = Copying(backgroundScope, 2.minutes) { clipboard }
        copying.copy("the code")
        delay(90.seconds)
        copying.copy("the code")
        delay(119.seconds)
        assertEquals("the code", now())
        delay(2.seconds)
        assertEquals("", now())

        // Quitting does not wait for it.
        copying.copy("another code")
        copying.clear()
        assertEquals("", now())
        copying.copy("the last code")
        clipboard.setContents(StringSelection("something else"), null)
        delay(3.minutes)
        assertEquals("something else", now())
    }

    /** The names are the ones Windows looks for, with the number 0. */
    @Test
    fun aCopiedCodeAsksToStayOutOfTheHistory() {
        val text = SecretText("the code")
        val map = SystemFlavorMap.getDefaultFlavorMap() as SystemFlavorMap
        val marks = text.transferDataFlavors.drop(1)
        assertEquals(SecretText.NAMES, marks.map { map.getNativesForFlavor(it).first() })
        for (mark in marks) assertContentEquals(ByteArray(4), (text.getTransferData(mark) as InputStream).readBytes())
        assertEquals("the code", text.getTransferData(DataFlavor.stringFlavor))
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
