package app.zerohead.mobile.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import app.zerohead.mobile.lib.MAX_MEDIA_BYTES
import app.zerohead.mobile.lib.MEDIA_SELECTION_LIMIT
import app.zerohead.mobile.lib.MAX_RECORDING_BYTES
import app.zerohead.mobile.lib.MOVE_REPLY_BYTES
import app.zerohead.mobile.lib.PhoneFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberPhonePicker(onTexts: ((Result<List<PhoneFile>>) -> Unit)?, onFile: (Result<PhoneFile>) -> Unit): PhonePicker? {
    val context = LocalContext.current
    val current = rememberUpdatedState(onFile)
    val scope = rememberCoroutineScope()
    val receive: (List<Uri>) -> Unit = { uris ->
        scope.launch {
            for (uri in uris) {
                try {
                    val file = withContext(Dispatchers.IO) { context.readFile(uri) }
                    current.value(Result.success(file))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    current.value(Result.failure(error))
                }
            }
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MEDIA_SELECTION_LIMIT), receive)
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), receive)
    val texts = if (onTexts == null) null else {
        val give = rememberUpdatedState(onTexts)
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        var left = MOVE_REPLY_BYTES
                        uris.map { context.readFile(it, left).also { file -> left -= file.bytes.size + 1 } }
                    }
                }
                give.value(result)
            }
        }
    }
    return PhonePicker(
        photos = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        documents = { includeDocuments ->
            val types = arrayOf("image/*", "video/*", "audio/*")
            documents.launch(if (includeDocuments) types + app.zerohead.mobile.lib.documentTypes.keys else types)
        },
        texts = { texts?.launch(arrayOf("text/plain", "text/markdown", "text/x-markdown")) },
    )
}

private fun Context.readFile(uri: Uri, limit: Int = MAX_MEDIA_BYTES): PhoneFile {
    val resolver = contentResolver
    val (name, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)?.takeIf(String::isNotBlank) ?: "Attachment"
                name to if (cursor.isNull(1)) 0L else cursor.getLong(1)
            } else null
        } ?: ("Attachment" to 0L)
    require(size <= limit) { "This file is too large." }
    val bytes = resolver.openInputStream(uri)?.use { it.readBounded(limit) } ?: error("The file could not be read.")
    return PhoneFile(name, resolver.getType(uri).orEmpty(), bytes)
}

private fun InputStream.readBounded(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val block = ByteArray(64 * 1024)
    while (true) {
        val count = read(block)
        if (count < 0) break
        require(out.size() + count <= limit) { "This file is too large." }
        out.write(block, 0, count)
    }
    return out.toByteArray()
}

internal class RequestPermission {
    var result: ((Boolean) -> Unit)? = null

    suspend fun ask(request: () -> Unit): Boolean = suspendCancellableCoroutine { waiting ->
        val reply: (Boolean) -> Unit = { granted -> if (waiting.isActive) waiting.resume(granted) }
        result = reply
        request()
    }

    fun deliver(granted: Boolean) {
        val reply = result
        result = null
        reply?.invoke(granted)
    }
}

@Composable
internal actual fun rememberPhoneMicrophone(): PhoneMicrophone? {
    val context = LocalContext.current
    val permission = remember { RequestPermission() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), permission::deliver)
    return object : PhoneMicrophone {
        override suspend fun start(): PhoneRecording {
            val name = Manifest.permission.RECORD_AUDIO
            check(context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED || permission.ask { ask.launch(name) }) {
                "Microphone permission was denied. Allow microphone access in your phone settings to dictate."
            }
            return AndroidRecording(context)
        }
    }
}

private class AndroidRecording(context: Context) : PhoneRecording {
    private val file = File.createTempFile("dictation-", ".m4a", context.cacheDir)
    @Suppress("DEPRECATION")
    private val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
    private var ended = false

    init {
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioChannels(1)
            recorder.setAudioSamplingRate(16_000)
            recorder.setAudioEncodingBitRate(64_000)
            recorder.setOutputFile(file.absolutePath)
            recorder.prepare()
            recorder.start()
        } catch (problem: Exception) {
            cancel()
            throw problem
        }
    }

    override suspend fun stop(): PhoneFile {
        check(!ended)
        ended = true
        try {
            try {
                recorder.stop()
            } finally {
                recorder.release()
            }
            return withContext(Dispatchers.IO) {
                PhoneFile("recording.m4a", "audio/mp4", file.inputStream().use { it.readBounded(MAX_RECORDING_BYTES) })
            }
        } finally {
            file.delete()
        }
    }

    override fun cancel() {
        if (ended) return
        ended = true
        recorder.release()
        file.delete()
    }
}

/** The provider only exposes the copy selected for viewing or sharing. */
class PhoneMediaProvider : FileProvider()

@Composable
internal actual fun rememberPhoneFileViewer(): PhoneFileViewer? {
    val context = LocalContext.current
    return remember(context) {
        object : PhoneFileViewer {
            override suspend fun view(file: PhoneFile) {
                val uri = prepare(file)
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }

            override suspend fun share(file: PhoneFile) {
                val uri = prepare(file)
                val send = Intent(Intent.ACTION_SEND).setType(file.mime)
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, "Share file"))
            }

            private suspend fun prepare(file: PhoneFile): Uri = withContext(Dispatchers.IO) {
                val root = File(context.cacheDir, "shared-media").apply { mkdirs() }
                root.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000 }?.forEach { it.deleteRecursively() }
                val folder = java.nio.file.Files.createTempDirectory(root.toPath(), "media-").toFile()
                val local = File(folder, file.name)
                local.writeBytes(file.bytes)
                FileProvider.getUriForFile(context, "${context.packageName}.media", local)
            }
        }
    }
}

internal actual suspend fun thumbnail(file: PhoneFile): ImageBitmap? = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 900) sample *= 2
    BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}
