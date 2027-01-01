package app.zerohead.mobile.android

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.zerohead.mobile.ZeroheadApp
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.data.Notifications
import app.zerohead.mobile.platform.AndroidPlatform
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ZeroheadApplication : Application() {
    /** One for the process, so the activity can be made again without another connection's key or store. */
    val platform: AndroidPlatform by lazy { AndroidPlatform(this, BuildConfig.CONNECT_URL, BuildConfig.VERSION_NAME, notifications) }

    /** Null in a build without the Firebase project's file (mobile/README.md). */
    val notifications: AndroidNotifications? by lazy { if (FirebaseApp.getApps(this).isEmpty()) null else AndroidNotifications(this) { platform.settings } }

    /** Reads messages when there is no screen. */
    val inbox by lazy { notifications?.let { Notifications(platform, it) { ConnectService(platform) } } }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A turned phone or a return from Recents is no press.
        if (savedInstanceState == null) opened(intent)
        setContent { ZeroheadApp(app.platform) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    override fun onResume() {
        super.onResume()
        app.platform.resumed(this)
    }

    override fun onPause() {
        super.onPause()
        app.platform.paused()
    }

    override fun onDestroy() {
        super.onDestroy()
        app.platform.destroyed(this)
    }

    private val app get() = application as ZeroheadApplication

    private fun opened(intent: Intent) {
        app.notifications?.opened(intent)
        app.platform.browser.opened(intent)
    }
}
