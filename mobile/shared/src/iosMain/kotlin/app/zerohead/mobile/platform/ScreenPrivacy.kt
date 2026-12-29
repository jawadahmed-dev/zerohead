package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

private var privateParts = 0

/** Whether the window is to be covered when the app leaves the front. `iOSApp.swift` asks this. */
fun screenIsPrivate(): Boolean = privateParts > 0

@Composable
actual fun KeepScreenPrivate() = DisposableEffect(Unit) {
    privateParts++
    onDispose { privateParts-- }
}
