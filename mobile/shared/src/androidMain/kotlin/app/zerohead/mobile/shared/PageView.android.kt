package app.zerohead.mobile.shared

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.io.encoding.Base64

internal actual suspend fun browsePage(html: String) = Unit

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
@Composable
internal actual fun PageView(html: String, modifier: Modifier) {
    val browser = LocalUriHandler.current
    AndroidView(modifier = modifier, factory = { context ->
        WebView(context).apply {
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
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    WebResourceResponse("text/plain", "UTF-8", null)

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
    }, onRelease = { it.stopLoading(); it.destroy() })
}
