@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.lib.MAX_MEDIA_BYTES
import app.zerohead.mobile.lib.MEDIA_SELECTION_LIMIT
import app.zerohead.mobile.lib.MAX_RECORDING_BYTES
import app.zerohead.mobile.lib.MOVE_REPLY_BYTES
import app.zerohead.mobile.lib.PhoneFile
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVEncoderBitRateKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.play
import platform.AVKit.AVPlayerViewController
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCompatible
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.UniformTypeIdentifiers.UTTypePDF
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.UniformTypeIdentifiers.UTTypeSpreadsheet
import platform.UniformTypeIdentifiers.UTTypeCommaSeparatedText
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume

private fun presenter(): UIViewController {
    var controller: UIViewController = checkNotNull(shownController)
    while (true) controller = controller.presentedViewController ?: return controller
}

@Composable
internal actual fun rememberPhonePicker(onTexts: ((Result<List<PhoneFile>>) -> Unit)?, onFile: (Result<PhoneFile>) -> Unit): PhonePicker? {
    val current = rememberUpdatedState(onFile)
    val giveTexts = rememberUpdatedState(onTexts)
    val scope = rememberCoroutineScope()
    val delegate = remember {
        IosPicker({ file -> scope.launch { current.value(file) } }, { files -> scope.launch { giveTexts.value?.invoke(files) } })
    }
    return PhonePicker(delegate::photos, { delegate.documents(it) }, { delegate.documents(true, texts = true) })
}

private class IosPicker(private val deliver: (Result<PhoneFile>) -> Unit, private val deliverTexts: (Result<List<PhoneFile>>) -> Unit) :
    NSObject(), PHPickerViewControllerDelegateProtocol, UIDocumentPickerDelegateProtocol {
    private var textOnly = false

    fun photos() {
        val config = PHPickerConfiguration().apply {
            filter = PHPickerFilter.anyFilterMatchingSubfilters(listOf(PHPickerFilter.imagesFilter, PHPickerFilter.videosFilter))
            preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCompatible
            selectionLimit = MEDIA_SELECTION_LIMIT.toLong()
        }
        val picker = PHPickerViewController(config).also { it.delegate = this }
        presenter().presentViewController(picker, animated = true, completion = null)
    }

    fun documents(includeDocuments: Boolean, texts: Boolean = false) {
        textOnly = texts
        val types = if (texts) listOf(UTTypePlainText) else listOf(UTTypeImage, UTTypeMovie, UTTypeAudio) + if (includeDocuments)
            listOf(UTTypePDF, UTTypeSpreadsheet, UTTypePlainText, UTTypeCommaSeparatedText) else emptyList()
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        picker.allowsMultipleSelection = true
        picker.delegate = this
        presenter().presentViewController(picker, animated = true, completion = null)
    }

    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        picker.dismissViewControllerAnimated(true, completion = null)
        for (result in didFinishPicking.filterIsInstance<PHPickerResult>()) {
            val provider = result.itemProvider
            val type = photoTypes.keys.firstOrNull { provider.hasItemConformingToTypeIdentifier(it) }
            if (type == null) {
                deliver(Result.failure(IllegalArgumentException("Choose a PNG, JPEG, WebP, GIF, MP4, WebM or MOV file.")))
                continue
            }
            provider.loadFileRepresentationForTypeIdentifier(type) { url, _ ->
                deliver(runCatching {
                    val file = readLocal(checkNotNull(url) { "The file could not be read." }, MAX_MEDIA_BYTES)
                    val mime = photoTypes.getValue(type)
                    val title = provider.suggestedName ?: file.name
                    file.copy(name = title, mime = mime)
                })
            }
        }
    }

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val urls = didPickDocumentsAtURLs.filterIsInstance<NSURL>()
        if (textOnly && urls.isNotEmpty()) {
            deliverTexts(runCatching {
                var left = MOVE_REPLY_BYTES
                urls.map { readPicked(it, left).also { file -> left -= file.bytes.size + 1 } }
            })
        } else for (url in urls) deliver(runCatching { readPicked(url, MAX_MEDIA_BYTES) })
    }

    private fun readPicked(url: NSURL, limit: Int): PhoneFile {
        val accessed = url.startAccessingSecurityScopedResource()
        try {
            return readLocal(url, limit)
        } finally {
            if (accessed) url.stopAccessingSecurityScopedResource()
        }
    }
}

private val photoTypes = linkedMapOf(
    "com.compuserve.gif" to "image/gif",
    "public.png" to "image/png",
    "org.webmproject.webp" to "image/webp",
    "public.jpeg" to "image/jpeg",
    "public.mpeg-4" to "video/mp4",
    "com.apple.quicktime-movie" to "video/quicktime",
)

private fun readLocal(url: NSURL, limit: Int): PhoneFile {
    val path = checkNotNull(url.path) { "The file could not be read." }
    val size = (NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)?.get(NSFileSize) as? NSNumber)?.longLongValue
        ?: error("The file could not be read.")
    require(size in 0..limit.toLong()) { "This file is too large." }
    val data = NSData.dataWithContentsOfFile(path) ?: error("The file could not be read.")
    require(data.length <= limit.toULong()) { "This file is too large." }
    return PhoneFile(url.lastPathComponent ?: "Attachment", "", data.toBytes())
}

@Composable
internal actual fun rememberPhoneMicrophone(): PhoneMicrophone? = remember {
    object : PhoneMicrophone {
        @Suppress("DEPRECATION")
        override suspend fun start(): PhoneRecording {
            val session = AVAudioSession.sharedInstance()
            val allowed = suspendCancellableCoroutine { waiting ->
                session.requestRecordPermission { granted -> if (waiting.isActive) waiting.resume(granted) }
            }
            check(allowed) { "Microphone permission was denied. Allow microphone access in your phone settings to dictate." }
            check(session.setCategory(AVAudioSessionCategoryPlayAndRecord, error = null) && session.setActive(true, error = null)) {
                "The microphone could not be started."
            }
            return IosRecording(session)
        }
    }
}

private class IosRecording(private val session: AVAudioSession) : PhoneRecording {
    private val path = NSTemporaryDirectory() + "dictation-" + newKey() + ".m4a"
    private val url = NSURL.fileURLWithPath(path)
    private val recorder = AVAudioRecorder(
        url,
        mapOf(AVFormatIDKey to 0x61616320, AVSampleRateKey to 16000, AVNumberOfChannelsKey to 1, AVEncoderBitRateKey to 64000),
        error = null,
    )

    init {
        if (!recorder.prepareToRecord() || !recorder.record()) {
            cancel()
            error("The microphone could not be started.")
        }
    }

    override suspend fun stop(): PhoneFile {
        recorder.stop()
        session.setActive(false, error = null)
        return try {
            withContext(Dispatchers.Default) { readLocal(url, MAX_RECORDING_BYTES).copy(name = "recording.m4a", mime = "audio/mp4") }
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    override fun cancel() {
        recorder.stop()
        session.setActive(false, error = null)
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }
}

@Composable
internal actual fun rememberPhoneFileViewer(): PhoneFileViewer? = remember { IosViewer() }

private class IosViewer : PhoneFileViewer {
    private var source: PreviewSource? = null

    override suspend fun view(file: PhoneFile) {
        val url = writeLocal(file)
        val controller = if (file.mime.startsWith("video/") || file.mime.startsWith("audio/")) {
            AVPlayerViewController().apply { player = AVPlayer(uRL = url) }
        } else {
            QLPreviewController().apply {
                val preview = PreviewSource(url)
                source = preview
                dataSource = preview
            }
        }
        presenter().presentViewController(controller, animated = true) {
            (controller as? AVPlayerViewController)?.player?.play()
        }
    }

    override suspend fun share(file: PhoneFile) {
        val url = writeLocal(file)
        val controller = UIActivityViewController(listOf(url), applicationActivities = null)
        val presenting = presenter()
        controller.popoverPresentationController?.sourceView = presenting.view
        presenting.presentViewController(controller, animated = true, completion = null)
    }
}

private class PreviewSource(private val url: NSURL) : NSObject(), QLPreviewControllerDataSourceProtocol {
    private val item = object : NSObject(), QLPreviewItemProtocol {
        override fun previewItemURL() = url
    }

    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): Long = 1
    override fun previewController(controller: QLPreviewController, previewItemAtIndex: Long): QLPreviewItemProtocol = item
}

private suspend fun writeLocal(file: PhoneFile): NSURL = withContext(Dispatchers.Default) {
    val manager = NSFileManager.defaultManager
    val path = NSTemporaryDirectory() + "shared-media-" + newKey()
    check(manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)) { "The file could not be opened." }
    val filename = "$path/${file.name}"
    val data = file.bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = file.bytes.size.toULong()) }
    check(data.writeToFile(filename, atomically = true)) { "The file could not be opened." }
    NSURL.fileURLWithPath(filename)
}

internal actual suspend fun thumbnail(file: PhoneFile): ImageBitmap? = withContext(Dispatchers.Default) {
    runCatching {
        val image = Image.makeFromEncoded(file.bytes)
        if (image.width.toLong() * image.height > 16_000_000) {
            image.close()
            null
        } else image.toComposeImageBitmap()
    }.getOrNull()
}
