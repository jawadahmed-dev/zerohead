package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties
import app.zerohead.mobile.desktop.DesktopWindow

@Composable
actual fun rememberStill(): Boolean = DesktopWindow.still

@Composable
actual fun SystemBars(topDark: Boolean, bottomDark: Boolean, page: Color) = Unit

@Composable
actual fun KeepScreenPrivate() = Unit

actual fun overTheApp() = DialogProperties(usePlatformDefaultWidth = false, scrimColor = Color.Transparent)

@Composable
actual fun OverTheApp() = Unit
