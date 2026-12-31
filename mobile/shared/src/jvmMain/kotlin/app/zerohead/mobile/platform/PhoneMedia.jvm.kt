package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.zerohead.mobile.desktop.DesktopWindow
import app.zerohead.mobile.desktop.privateFolder
import app.zerohead.mobile.desktop.readFiles
import app.zerohead.mobile.lib.MAX_RECORDING_BYTES
import app.zerohead.mobile.lib.MOVE_REPLY_BYTES
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.lib.documentTypes
import app.zerohead.mobile.lib.fileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.GraphicsEnvironment
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread

/** What a test gives as the picked file and the recording. There is no picker or microphone in a test. */
internal object DesktopMedia {
    var picked: PhoneFile? = null
    var recorded: PhoneFile? = null
}

private val media = listOf("png", "jpg", "jpeg", "webp", "gif", "mp4", "webm", "mov")
private val sounds = listOf("mp3", "wav", "ogg", "opus", "m4a", "flac")

@Composable
internal actual fun rememberPhonePicker(onTexts: ((Result<List<PhoneFile>>) -> Unit)?, onFile: (Result<PhoneFile>) -> Unit): PhonePicker? {
    val scope = rememberCoroutineScope()
    val give = rememberUpdatedState(onFile)
    val giveTexts = rememberUpdatedState(onTexts)
    return remember(scope) {
        fun pick(title: String, kinds: List<String>) {
            DesktopMedia.picked?.let { return give.value(Result.success(it)) }
            if (GraphicsEnvironment.isHeadless()) return
            val files = chooseFiles(title, kinds)
            scope.launch { readFiles(files).forEach { give.value(it) } }
        }
        PhonePicker(
            photos = { pick("Photos and videos", media) },
            documents = { all -> pick("Choose files", media + sounds + if (all) documentTypes.values + "markdown" else emptyList()) },
            texts = texts@{
                DesktopMedia.picked?.let { giveTexts.value?.invoke(Result.success(listOf(it))); return@texts }
                if (GraphicsEnvironment.isHeadless()) return@texts
                val files = chooseFiles("Choose replies", replyFileEndings)
                if (files.isNotEmpty()) scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            var left = MOVE_REPLY_BYTES
                            files.map { file ->
                                require(file.length() <= left)
                                val bytes = file.inputStream().use { it.readNBytes(left + 1) }
                                require(bytes.size <= left)
                                left -= bytes.size + 1
                                PhoneFile(file.name, "", bytes)
                            }
                        }
                    }
                    giveTexts.value?.invoke(result)
                }
            },
        )
    }
}

/** The system's own dialog. [kinds] are the endings it offers. */
internal fun chooseFiles(title: String, kinds: List<String>, several: Boolean = true): List<File> {
    val dialog = FileDialog(DesktopWindow.frame, title, FileDialog.LOAD)
    dialog.isMultipleMode = several
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in kinds }
    // Windows does not ask the filter, and takes patterns in place of a name.
    if (System.getProperty("os.name").startsWith("Windows")) dialog.file = kinds.joinToString(";") { "*.$it" }
    dialog.isVisible = true
    return dialog.files.toList().also { dialog.dispose() }
}

/** Asks where to save and writes it there. The system asks before it replaces a file. */
internal suspend fun saveAs(name: String, bytes: ByteArray) {
    val to = chooseTarget("Save", name)
    if (to != null) withContext(Dispatchers.IO) { to.writeBytes(bytes) }
}

/** Asks where to write a file called [name]. */
internal fun chooseTarget(title: String, name: String): File? {
    val dialog = FileDialog(DesktopWindow.frame, title, FileDialog.SAVE)
    dialog.file = name
    dialog.isVisible = true
    return dialog.files.firstOrNull().also { dialog.dispose() }
}

@Composable
internal actual fun rememberPhoneMicrophone(): PhoneMicrophone? = remember {
    object : PhoneMicrophone {
        override suspend fun start(): PhoneRecording {
            val given = DesktopMedia.recorded
            if (given != null) return object : PhoneRecording {
                override suspend fun stop(): PhoneFile = given
                override fun cancel() = Unit
            }
            return withContext(Dispatchers.IO) { LineRecording() }
        }
    }
}

/** What is spoken as a WAV: the computer turns it into words, so a voice's 16,000 a second are enough. */
private class LineRecording : PhoneRecording {
    private val format = AudioFormat(16_000f, 16, 1, true, false)
    private val line: TargetDataLine = try {
        AudioSystem.getTargetDataLine(format).apply { open(format) }
    } catch (error: Exception) {
        throw IllegalStateException("No microphone could be opened. Check that one is connected and that this app may use it.", error)
    }
    private val sound = ByteArrayOutputStream()

    @Volatile private var ended = false
    private val reader = thread(name = "microphone", isDaemon = true) {
        val block = ByteArray(8 * 1024)
        while (!ended && sound.size() < MAX_RECORDING_BYTES - block.size) {
            val read = line.read(block, 0, block.size)
            if (read <= 0) break
            sound.write(block, 0, read)
        }
    }

    init {
        line.start()
    }

    override suspend fun stop(): PhoneFile = withContext(Dispatchers.IO) {
        end()
        reader.join(2_000)
        val bytes = sound.toByteArray()
        check(bytes.isNotEmpty()) { "Nothing was recorded." }
        val out = ByteArrayOutputStream()
        AudioSystem.write(AudioInputStream(bytes.inputStream(), format, bytes.size.toLong() / format.frameSize), AudioFileFormat.Type.WAVE, out)
        PhoneFile("recording.wav", "audio/wav", out.toByteArray())
    }

    override fun cancel() = end()

    private fun end() {
        ended = true
        line.stop()
        line.close()
    }
}

/** Shows a file with the program the system has for it. "Share" is "save a copy" on a computer. */
internal object SystemViewer : PhoneFileViewer {
    // Gone with the app, and what a crash left behind after a day.
    private val folder: Path by lazy {
        val all = privateFolder(Path.of(System.getProperty("java.io.tmpdir"), "zerohead-app-${System.getProperty("user.name").filter(Char::isLetterOrDigit)}"))
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        all.toFile().listFiles()?.filter { it.lastModified() < old }?.forEach(File::deleteRecursively)
        Files.createTempDirectory(all, "open-").also { mine -> Runtime.getRuntime().addShutdownHook(Thread { mine.toFile().deleteRecursively() }) }
    }

    /** A copy in a folder of its own, so that it keeps its name. */
    internal fun write(file: PhoneFile): File =
        Files.createTempDirectory(folder, "file-").resolve(fileName(file.name, file.mime)).also { Files.write(it, file.bytes) }.toFile()

    override suspend fun view(file: PhoneFile) = withContext(Dispatchers.IO) {
        check(!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            "This computer has no program set up to open files. Save a copy instead."
        }
        val copy = write(file)
        try {
            Desktop.getDesktop().open(copy)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            error("No program could open this file. Save a copy instead.")
        }
    }

    override suspend fun share(file: PhoneFile) = saveAs(fileName(file.name, file.mime), file.bytes)
}

@Composable
internal actual fun rememberPhoneFileViewer(): PhoneFileViewer? = SystemViewer

private const val THUMBNAIL = 900

/** Small enough to keep. A picture that says it is enormous is left out before anything is decoded. */
internal actual suspend fun thumbnail(file: PhoneFile): ImageBitmap? = withContext(Dispatchers.Default) {
    val codec = runCatching { Codec.makeFromData(Data.makeFromBytes(file.bytes)) }.getOrNull() ?: return@withContext null
    codec.use {
        val pixels = it.width.toLong() * it.height
        if (pixels <= 0 || pixels > 80_000_000) return@withContext null
        val whole = runCatching { Bitmap().also { bitmap -> bitmap.allocPixels(it.imageInfo); it.readPixels(bitmap) } }.getOrNull() ?: return@withContext null
        val scale = minOf(1f, THUMBNAIL.toFloat() / maxOf(it.width, it.height))
        val image = Image.makeFromBitmap(whole)
        if (scale == 1f) return@withContext image.toComposeImageBitmap()
        val wide = (it.width * scale).toInt().coerceAtLeast(1)
        val high = (it.height * scale).toInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(wide, high)
        surface.canvas.drawImageRect(image, Rect.makeWH(it.width.toFloat(), it.height.toFloat()), Rect.makeWH(wide.toFloat(), high.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
        surface.makeImageSnapshot().toComposeImageBitmap()
    }
}
