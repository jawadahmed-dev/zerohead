package app.zerohead.mobile.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.util.WeakHashMap

private fun still(context: Context) = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
actual fun rememberStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(still(context)) }
    LifecycleResumeEffect(context) {
        still = still(context)
        onPauseOrDispose {}
    }
    return still
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
actual fun SystemBars(topDark: Boolean, bottomDark: Boolean, page: Color) {
    val view = LocalView.current
    val window = view.context.activity()?.window ?: return
    SideEffect {
        window.setBackgroundDrawable(ColorDrawable(page.toArgb()))
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !topDark
            isAppearanceLightNavigationBars = !bottomDark
        }
    }
}

/** How many parts of each window ask for it at the moment. */
private val privateParts = WeakHashMap<Window, Int>()

private fun Window.askPrivate(more: Int) {
    val parts = (privateParts[this] ?: 0) + more
    privateParts[this] = parts
    if (parts > 0) addFlags(WindowManager.LayoutParams.FLAG_SECURE) else clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

@Composable
actual fun KeepScreenPrivate() {
    val view = LocalView.current
    // A dialog has a window of its own, and the app under it still shows what led to it.
    DisposableEffect(view) {
        val windows = listOfNotNull(view.context.activity()?.window, (view.parent as? DialogWindowProvider)?.window).distinct()
        windows.forEach { it.askPrivate(1) }
        onDispose { windows.forEach { it.askPrivate(-1) } }
    }
}

actual fun overTheApp() = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
actual fun OverTheApp() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
    }
}
