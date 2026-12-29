package app.zerohead.mobile.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** The path of the way back, which Android opens in this app (`AndroidManifest.xml`). */
private const val BACK = "/app/signed-in"

/**
 * Signing in with Google in a tab of the phone's browser (a Custom Tab). It comes back through a link
 * that Android has verified as this app's own, so no other app can take it.
 */
class AndroidBrowserSignIn(private val context: Context) : BrowserSignIn {
    private var waiting: CompletableDeferred<String?>? = null
    private var activity = WeakReference<Activity>(null)
    private var left = false

    override suspend fun ask(address: (to: String) -> String): String? = withContext(Dispatchers.Main) {
        waiting?.complete(null)
        val answer = CompletableDeferred<String?>()
        waiting = answer
        left = false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(address("to=android")))
            // This is all that makes it a Custom Tab: a browser that knows them reads it, any other opens its own window.
            .putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        val from = activity.get()
        if (from == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            (from ?: context).startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            waiting = null
            throw IllegalStateException("This phone has no browser to sign in with.")
        }
        try {
            answer.await()
        } finally {
            if (waiting === answer) waiting = null
        }
    }

    /** Called with whatever starts the activity. Only the way back is taken, and only while somebody waits for it. */
    fun opened(intent: Intent) {
        val data = intent.data ?: return
        if (intent.action != Intent.ACTION_VIEW || data.path != BACK) return
        waiting?.complete(data.toString())
        intent.data = null
    }

    fun paused() {
        if (waiting != null) left = true
    }

    /** The person is here again. When nothing came back a moment later, they closed the page. */
    fun resumed(activity: Activity) {
        this.activity = WeakReference(activity)
        val answer = waiting ?: return
        if (left) Handler(Looper.getMainLooper()).postDelayed({ answer.complete(null) }, 1_000)
    }
}
