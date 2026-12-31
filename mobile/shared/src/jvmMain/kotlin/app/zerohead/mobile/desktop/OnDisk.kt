package app.zerohead.mobile.desktop

import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.lib.PhoneFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** One file each in a [folder] that only this user can open. Their names are ours, and what the owner called them is in the draft. */
internal class OnDisk(private val folder: Path) : WaitingFiles {
    override suspend fun put(file: PhoneFile) = withContext(Dispatchers.IO) {
        val kept = WaitingFile(newKey(), file.name, file.mime, file.bytes.size.toLong())
        check(Files.notExists(folder, LinkOption.NOFOLLOW_LINKS) || ownFolder())
        privateFolder(folder)
        Files.write(place(kept), file.bytes)
        kept
    }

    override suspend fun get(file: WaitingFile): PhoneFile? = withContext(Dispatchers.IO) {
        runCatching { PhoneFile(file.name, file.mime, Files.readAllBytes(place(file))) }.getOrNull()
    }

    override suspend fun drop(file: WaitingFile) {
        withContext(Dispatchers.IO) { runCatching { Files.deleteIfExists(place(file)) } }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { clearFiles() }

    /** Only files with the names put() gave them. Never descend into a folder or a link. */
    fun clearFiles() {
        if (!ownFolder()) return
        for (file in folder.toFile().listFiles().orEmpty()) {
            val _ = runCatching {
                if (UUID.fromString(file.name).toString() == file.name && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(file.toPath())
            }
        }
    }

    fun ownFolder(): Boolean {
        val entry = runCatching { Files.readAttributes(folder, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: return false
        return entry.isDirectory && !entry.isOther && !entry.isSymbolicLink
    }

    /** The ID comes back from the settings, so it may only name a file in here. */
    private fun place(file: WaitingFile): Path {
        check(ownFolder())
        require(file.id.isNotEmpty() && file.id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "${file.name} could not be read." }
        return folder.resolve(file.id)
    }
}
