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
import platform.Foundation.NSFileHandle
import platform.Foundation.NSObject
import platform.Foundation.NSURL
import platform.Foundation.base64EncodedStringWithOptions
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTType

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
                                val file = NSFileHandle.fileHandleForReadingFromURL(url, null) ?: error("Could not read archive file.")
                                val data = try { file.readDataOfLength((BUNDLE_MAX_BYTES + 1).toULong()) } finally { file.closeFile() }
                                require(data.length <= BUNDLE_MAX_BYTES.toULong()) { "The archive is larger than 1.4 MB." }
                                CompanyBundle.Archive(url.lastPathComponent ?: "Company bundle", data.base64EncodedStringWithOptions(0u))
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
        val type = UTType.typeWithIdentifier("org.gnu.gnu-zip-archive") ?: UTType.typeWithIdentifier("public.data")
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOfNotNull(type), asCopy = true)
        picker.delegate = delegate
        shownController?.presentViewController(picker, animated = true, completion = null)
    }
}
