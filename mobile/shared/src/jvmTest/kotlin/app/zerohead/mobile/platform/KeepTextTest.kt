package app.zerohead.mobile.platform

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals

class KeepTextTest {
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
