package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties

/** Whether the owner asked the phone for less motion. Read again when he comes back to the app. */
@Composable
expect fun rememberStill(): Boolean

/**
 * The phone's own bars over the app: light icons where what is under them is dark. [page] is what
 * shows for a moment where the app has not drawn yet.
 */
@Composable
expect fun SystemBars(topDark: Boolean, bottomDark: Boolean, page: Color)

/** While this is on the screen, no screenshot, recording or list of open apps shows it. A desktop has no such thing. */
@Composable
expect fun KeepScreenPrivate()

/** A dialog that covers the whole screen, also under the phone's bars, and draws all of itself. */
expect fun overTheApp(): DialogProperties

/** Inside such a dialog: takes away what the phone adds to one, its dimming and its own motion. */
@Composable
expect fun OverTheApp()
