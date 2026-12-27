@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.popoverPresentationController

@Composable
internal actual fun rememberShareFile(): suspend (String, ByteArray) -> Unit = remember {
    { name, bytes ->
        val filename = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"), "_")
        require(filename.endsWith(".zerohead.tar.gz") && bytes.isNotEmpty()) { "The company bundle could not be shared." }
        val window = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() }
        var parent = checkNotNull(window?.rootViewController) { "The share sheet could not be opened." }
        while (parent.presentedViewController != null) parent = checkNotNull(parent.presentedViewController)
        val directory = NSTemporaryDirectory().trimEnd('/') + "/company-bundle-${NSUUID().UUIDString}"
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(directory, true, null, null)) { "The company bundle could not be saved on this phone." }
        val path = "$directory/$filename"
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        if (!files.createFileAtPath(path, data, null)) {
            files.removeItemAtPath(directory, null)
            error("The company bundle could not be saved on this phone.")
        }
        val sheet = UIActivityViewController(listOf(NSURL.fileURLWithPath(path)), null)
        sheet.popoverPresentationController?.sourceView = parent.view
        suspendCancellableCoroutine { result ->
            sheet.completionWithItemsHandler = { _, _, _, _ ->
                files.removeItemAtPath(directory, null)
                if (result.isActive) result.resume(Unit)
            }
            parent.presentViewController(sheet, true, null)
        }
    }
}
