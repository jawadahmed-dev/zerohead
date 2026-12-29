package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties

/* The JVM only runs the tests. */

@Composable
actual fun rememberStill(): Boolean = false

@Composable
actual fun SystemBars(topDark: Boolean, bottomDark: Boolean, page: Color) = Unit

@Composable
actual fun KeepScreenPrivate() = Unit

actual fun overTheApp() = DialogProperties(usePlatformDefaultWidth = false, scrimColor = Color.Transparent)

@Composable
actual fun OverTheApp() = Unit
