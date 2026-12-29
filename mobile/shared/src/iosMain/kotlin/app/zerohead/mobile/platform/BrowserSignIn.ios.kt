package app.zerohead.mobile.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The bundle ID, which is also the scheme that leads back to the app (PROTOCOL.md §16). */
private const val SCHEME = "app.zerohead.mobile"

/** Signing in with Google in the iPhone's own sheet for it, which has Safari's sign-ins. */
internal class IosBrowserSignIn : BrowserSignIn {
    /** The sheet is gone when nobody holds it. */
    private var open: ASWebAuthenticationSession? = null
    private val window = object : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
        override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor =
            UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() } ?: UIWindow()
    }

    override suspend fun ask(address: (to: String) -> String): String? = withContext(Dispatchers.Main) {
        try {
            suspendCancellableCoroutine { waiting ->
                val session = ASWebAuthenticationSession(NSURL(string = address("to=iphone")), SCHEME) { back, error ->
                    if (!waiting.isActive) return@ASWebAuthenticationSession
                    when {
                        back != null -> waiting.resume(back.absoluteString)
                        error == null || error.code == ASWebAuthenticationSessionErrorCodeCanceledLogin -> waiting.resume(null)
                        else -> waiting.resumeWithException(IllegalStateException("The sign-in page could not be opened."))
                    }
                }
                session.presentationContextProvider = window
                open = session
                waiting.invokeOnCancellation { session.cancel() }
                if (!session.start() && waiting.isActive) waiting.resumeWithException(IllegalStateException("The sign-in page could not be opened."))
            }
        } finally {
            open = null
        }
    }
}
