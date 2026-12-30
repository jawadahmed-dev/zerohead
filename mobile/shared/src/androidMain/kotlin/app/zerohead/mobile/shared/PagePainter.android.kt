package app.zerohead.mobile.shared

import android.annotation.SuppressLint
import android.app.Service
import android.app.Presentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.view.View
import android.view.Surface
import android.view.WindowManager
import android.webkit.JsResult
import android.webkit.JsPromptResult
import android.webkit.PermissionRequest
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal actual fun pagePainter(): PagePainter? {
    val context = LocalContext.current.applicationContext
    return remember(context) { PagePainter { source, size -> context.capture(source, size) } }
}

private suspend fun Context.capture(source: ByteArray, size: PageSize): ByteArray? {
    val suffix = UUID.randomUUID().toString()
    val (client, server) = ParcelFileDescriptor.createSocketPair()
    val dead = CompletableDeferred<Unit>()
    var bound = false
    lateinit var connection: ServiceConnection
    try {
        return suspendCancellableCoroutine { answer ->
            connection = object : ServiceConnection {
                override fun onServiceDisconnected(name: ComponentName) = Unit
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if (!answer.isActive) return
                    try {
                        binder.linkToDeath({ dead.complete(Unit) }, 0)
                        Messenger(binder).send(Message.obtain().apply { obj = server })
                        server.close()
                    } catch (_: Exception) {
                        answer.resume(null)
                        return
                    }
                    thread(name = "Read page", isDaemon = true) {
                        answer.resume(runCatching {
                            val output = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(client))
                            output.writeUTF(suffix)
                            output.writeInt(size.width)
                            output.writeInt(size.pixels)
                            output.writeInt(size.text)
                            output.writeBoolean(size.dark)
                            output.writeBoolean(size.printed)
                            output.writeInt(source.size)
                            output.write(source)
                            output.flush()
                            val input = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(client))
                            val count = input.readInt()
                            require(count in 1..MAX_PAGE_PNG)
                            ByteArray(count).also { input.readFully(it) }
                        }.getOrNull())
                    }
                }
            }
            bound = bindService(Intent(this, PageService::class.java), connection, Context.BIND_AUTO_CREATE)
            if (!bound) answer.resume(null)
        }
    } finally {
        val _ = runCatching { Os.shutdown(client.fileDescriptor, OsConstants.SHUT_RDWR) }
        client.close()
        server.close()
        if (bound) unbindService(connection)
        withContext(NonCancellable + Dispatchers.IO) {
            if (bound) withTimeoutOrNull(300) { dead.await() }
            File(dataDir, "app_webview_$suffix").deleteRecursively()
            File(cacheDir, "WebView_$suffix").deleteRecursively()
        }
    }
}

// The UI thread that creates and paints this WebView belongs to a disposable process.
// Only the private socket crosses Binder. It also signals that the reader has gone.
class PageService : Service() {
    private fun end() = Process.killProcess(Process.myPid())
    override fun onUnbind(intent: Intent): Boolean { end(); return false }
    override fun onBind(intent: Intent): IBinder = Messenger(Handler(Looper.getMainLooper()) { message ->
        val pipe = message.obj as ParcelFileDescriptor
        thread(name = "Page deadline", isDaemon = true) {
            try {
                val input = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(pipe))
                val suffix = UUID.fromString(input.readUTF()).toString()
                val size = PageSize(input.readInt(), input.readInt(), input.readInt(), input.readBoolean(), input.readBoolean())
                val count = input.readInt()
                require(count in 1..524288)
                val bytes = ByteArray(count).also { input.readFully(it) }
                val html = offlinePage(bytes, size.dark, size.printed, width = size.width, text = size.text)
                Handler(mainLooper).post {
                    val _ = runCatching { paint(pipe, suffix, html, size) }.onFailure { end() }
                }
                input.read()
            } finally { end() }
        }
        true
    }).binder

    @SuppressLint("SetJavaScriptEnabled")
    private fun paint(pipe: ParcelFileDescriptor, suffix: String, html: String, size: PageSize) {
        WebView.setDataDirectorySuffix(suffix)
        CookieManager.getInstance().setAcceptCookie(false)
        // VisualStateCallback only guarantees the next draw for an attached view.
        // A private virtual display has no surface on the person's screen.
        val surface = Surface(SurfaceTexture(false).apply { setDefaultBufferSize(size.pixels, 32) })
        val dpi = resources.displayMetrics.densityDpi
        val display = checkNotNull(getSystemService(DisplayManager::class.java)).createVirtualDisplay(
            "Page", size.pixels, 32, dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
        ) ?: error("No display")
        val presentation = Presentation(this, display.display)
        presentation.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val web = WebView(presentation.context)
        presentation.setContentView(web)
        presentation.show()
        fun layout(height: Int) {
            web.measure(View.MeasureSpec.makeMeasureSpec(size.pixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, size.pixels, height)
        }
        web.settings.apply {
            blockNetworkLoads = true
            allowContentAccess = false
            allowFileAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            textZoom = 100
            javaScriptEnabled = true
        }
        web.isSaveEnabled = false
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        web.setDownloadListener { _, _, _, _, _ -> end() }
        web.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (localPageResource(request.url.scheme)) null else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.toString() !in setOf("about:blank", "about:srcdoc")
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { end(); return true }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean { result.cancel(); return true }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean { result.cancel(); return true }
            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean { result.cancel(); return true }
            override fun onReceivedTitle(view: WebView, title: String?) {
                if (title == null || !title.startsWith("ready:")) return
                val height = runCatching { size.height(title.drop(6).toInt()) }.getOrElse { end(); return }
                display.resize(size.pixels, height, dpi)
                layout(height)
                view.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        try {
                            val bitmap = Bitmap.createBitmap(size.pixels, height, Bitmap.Config.ARGB_8888)
                            view.draw(Canvas(bitmap))
                            val result = ByteArrayOutputStream()
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, result) || result.size() > MAX_PAGE_PNG) return
                            val out = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(pipe))
                            out.writeInt(result.size())
                            result.writeTo(out)
                            out.flush()
                        } finally {
                            presentation.dismiss()
                            web.destroy()
                            display.release()
                            surface.release()
                            end()
                        }
                    }
                })
            }
        }
        layout(32)
        web.loadData(Base64.encode(html.encodeToByteArray()), "text/html", "base64")
    }
}
