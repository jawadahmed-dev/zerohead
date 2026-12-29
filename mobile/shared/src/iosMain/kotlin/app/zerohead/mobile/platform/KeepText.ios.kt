package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.popoverPresentationController
import kotlin.coroutines.resume

/** The iPhone's own sheet also saves to Files and prints, so there is one way for all of them. */
@Composable
actual fun rememberKeepText(): KeepText = remember {
    KeepText(
        shareWarns = "Save to Files and Print keep the code with you. Any other app you choose can read it and may keep it, so take only one that you trust with it, such as your password manager.",
        share = { text ->
            val window = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() }
            var parent = checkNotNull(window?.rootViewController) { "The share sheet could not be opened." }
            while (parent.presentedViewController != null) parent = checkNotNull(parent.presentedViewController)
            val sheet = UIActivityViewController(listOf(text), null)
            sheet.popoverPresentationController?.sourceView = parent.view
            suspendCancellableCoroutine { waiting ->
                sheet.completionWithItemsHandler = { _, done, _, _ -> if (waiting.isActive) waiting.resume(done) }
                parent.presentViewController(sheet, true, null)
            }
        },
    )
}
