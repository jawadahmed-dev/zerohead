package app.zerohead.mobile.screens.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.zerohead.mobile.data.CompanyBundle
import app.zerohead.mobile.platform.shownController
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.dataWithContentsOfFile
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@Composable
internal actual fun rememberBundlePicker(onPicked: (Result<CompanyBundle.Archive>) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onPicked)
    val scope = rememberCoroutineScope()
    val delegate = remember(scope) {
        object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                scope.launch {
                    val bundle = withContext(Dispatchers.Default) {
                        runCatching {
                            val scoped = url.startAccessingSecurityScopedResource()
                            try {
                                val path = url.path ?: error("Could not read archive file.")
                                val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
                                val size = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue ?: error("Could not read archive file.")
                                require(size in 0..BUNDLE_MAX_BYTES.toLong()) { "The archive is larger than 1.4 MB." }
                                val data = NSData.dataWithContentsOfFile(path) ?: error("Could not read archive file.")
                                require(data.length <= BUNDLE_MAX_BYTES.toULong()) { "The archive is larger than 1.4 MB." }
                                CompanyBundle.Archive(url.lastPathComponent ?: "Company bundle", data.base64EncodedStringWithOptions(0uL))
                            } finally {
                                if (scoped) url.stopAccessingSecurityScopedResource()
                            }
                        }
                    }
                    callback.value(bundle)
                }
            }
        }
    }
    return {
        val types = listOf("org.gnu.gnu-zip-archive", "org.gnu.gnu-zip-tar-archive")
            .mapNotNull { UTType.typeWithIdentifier(it) }
            .ifEmpty { listOfNotNull(UTType.typeWithIdentifier("public.data")) }
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        picker.delegate = delegate
        shownController?.presentViewController(picker, animated = true, completion = null)
    }
}
