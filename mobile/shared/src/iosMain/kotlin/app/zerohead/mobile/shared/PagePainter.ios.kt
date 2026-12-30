@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import app.zerohead.mobile.platform.toBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSNumber
import platform.UIKit.UIColor
import platform.UIKit.UIImagePNGRepresentation
import platform.WebKit.WKContentRuleListStore
import platform.WebKit.WKContentWorld
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKSnapshotConfiguration
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import kotlin.coroutines.resume

@Composable
internal actual fun pagePainter(): PagePainter? = PhonePainter

private const val RULES = """[{"trigger":{"url-filter":".*"},"action":{"type":"block"}},
    {"trigger":{"url-filter":"^about:"},"action":{"type":"ignore-previous-rules"}},
    {"trigger":{"url-filter":"^data:"},"action":{"type":"ignore-previous-rules"}},
    {"trigger":{"url-filter":"^blob:"},"action":{"type":"ignore-previous-rules"}}]"""

private object PhonePainter : PagePainter {
    override suspend fun draw(source: ByteArray, size: PageSize): ByteArray? {
        val html = withContext(Dispatchers.Default) { offlinePage(source, size.dark, size.printed, width = size.width, text = size.text) }
        val guard = SnapshotGuard(size)
        return try {
            suspendCancellableCoroutine { answer ->
                guard.done = { if (answer.isActive) answer.resume(it) }
                val store = WKContentRuleListStore.defaultStore() ?: return@suspendCancellableCoroutine answer.resume(null)
                store.compileContentRuleListForIdentifier("offline", RULES) { rules, _ ->
                    if (!answer.isActive) return@compileContentRuleListForIdentifier
                    if (rules == null) { answer.resume(null); return@compileContentRuleListForIdentifier }
                    val config = WKWebViewConfiguration().apply {
                        websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                        preferences.javaScriptCanOpenWindowsAutomatically = false
                        userContentController.addContentRuleList(rules)
                    }
                    guard.view = WKWebView(CGRectMake(0.0, 0.0, size.width.toDouble(), 32.0), config).apply {
                        opaque = false
                        backgroundColor = UIColor.clearColor
                        navigationDelegate = guard
                        loadHTMLString(html, baseURL = null)
                    }
                }
            }
        } finally {
            guard.done = {}
            guard.view?.navigationDelegate = null
            guard.view?.stopLoading()
            guard.view = null
        }
    }
}

private class SnapshotGuard(val size: PageSize) : NSObject(), WKNavigationDelegateProtocol {
    var view: WKWebView? = null
    var done: (ByteArray?) -> Unit = {}
    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) = done(null)

    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val url = decidePolicyForNavigationAction.request.URL?.absoluteString
        decisionHandler(if (url == "about:blank" || url == "about:srcdoc") WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
    }

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        webView.callAsyncJavaScript("return (await window.pageReady).height", null, null, WKContentWorld.pageWorld) { value, _ ->
            if (view == null) return@callAsyncJavaScript
            val h = (value as? NSNumber)?.intValue ?: 0
            val pixels = runCatching { size.height(h) }.getOrElse { done(null); return@callAsyncJavaScript }
            webView.setFrame(CGRectMake(0.0, 0.0, size.width.toDouble(), pixels.toDouble() * size.width / size.pixels))
            val shot = WKSnapshotConfiguration().apply {
                afterScreenUpdates = true
                snapshotWidth = NSNumber(double = size.pixels / webView.contentScaleFactor)
            }
            webView.takeSnapshotWithConfiguration(shot) { image, _ ->
                val data = image?.let { UIImagePNGRepresentation(it) }
                done(data?.takeIf { it.length <= MAX_PAGE_PNG.toULong() }?.toBytes())
            }
        }
    }
}
