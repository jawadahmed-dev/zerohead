package app.zerohead.mobile.shared

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import app.zerohead.mobile.parts.Note
import java.io.ByteArrayInputStream
import kotlin.io.encoding.Base64

internal actual suspend fun browsePage(html: String) = Unit

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
@Composable
internal actual fun PageView(html: String, modifier: Modifier) {
    val browser = LocalUriHandler.current
    val renderer = remember(html) { PageRenderer() }
    if (renderer.gone) {
        Note("This page stopped working. Go back to the conversation.")
        return
    }
    AndroidView(modifier = modifier, factory = { context ->
        WebView(context).apply {
            // With Compose's default, WRAP_CONTENT, Android lays the page out with a height of 0 and 100vh shows nothing.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.apply {
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                domStorageEnabled = false
                databaseEnabled = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                setGeolocationEnabled(false)
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                javaScriptEnabled = true
            }
            isSaveEnabled = false
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setDownloadListener { _, _, _, _, _ -> }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (localPageResource(request.url.scheme)) null
                    else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean = renderer.stopped()

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val address = request.url
                    if (request.isForMainFrame && request.hasGesture() && address.scheme in setOf("http", "https")) {
                        runCatching { browser.openUri(address.toString()) }.getOrDefault(Unit)
                    }
                    return address.toString() !in setOf("about:blank", "about:srcdoc")
                }
            }
            loadData(Base64.encode(html.encodeToByteArray()), "text/html", "base64")
        }
    }, onRelease = { if (!renderer.gone) it.stopLoading(); it.destroy() })
}
