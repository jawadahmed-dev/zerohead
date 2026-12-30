@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.zerohead.mobile.parts.Note
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.cValue
import platform.CoreGraphics.CGRect
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyAllow
import platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyCancel
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

internal actual suspend fun browsePage(html: String) = Unit

@Composable
internal actual fun PageView(html: String, modifier: Modifier) {
    val browser = LocalUriHandler.current
    var stopped by remember(html) { mutableIntStateOf(0) }
    if (stopped >= 2) {
        Note("This page stopped working twice. Go back to the conversation.")
        return
    }
    // WebKit keeps only a weak reference to its delegate.
    val guard = remember(browser) {
        object : NSObject(), WKNavigationDelegateProtocol {
            override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
                stopped++
                if (stopped == 1) webView.loadHTMLString(html, baseURL = null)
            }

            override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
                val action = decidePolicyForNavigationAction
                val url = action.request.URL?.absoluteString.orEmpty()
                val local = url == "about:blank" || url == "about:srcdoc"
                decisionHandler(if (local) WKNavigationActionPolicyAllow else WKNavigationActionPolicyCancel)
                // Only the trusted, outer viewer can navigate, after showing the whole address.
                if (action.targetFrame?.mainFrame == true && (url.startsWith("https://") || url.startsWith("http://"))) {
                    runCatching { browser.openUri(url) }.getOrDefault(Unit)
                }
            }
        }
    }
    UIKitView(modifier = modifier, factory = {
        val config = WKWebViewConfiguration().apply {
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
            preferences.javaScriptCanOpenWindowsAutomatically = false
            defaultWebpagePreferences.allowsContentJavaScript = true
        }
        WKWebView(cValue<CGRect>(), config).apply {
            navigationDelegate = guard
            allowsLinkPreview = false
            loadHTMLString(html, baseURL = null)
        }
    }, onRelease = { it.stopLoading(); it.navigationDelegate = null })
}
