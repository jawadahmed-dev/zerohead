package app.zerohead.mobile.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/* On a phone the bar at the bottom floats over the screen, and on Today the row at the top does too. */

/** What the floating bar covers at the bottom. A list ends above it, and 0 where there is none. */
val LocalBarRoom = compositionLocalOf { 0.dp }

/** What lies over the top of Today. 0 everywhere else. */
internal val LocalTopRoom = compositionLocalOf { 0.dp }

/** How the row at the top stands over Today. */
@Stable
internal class TopCover {
    /** The landscape shows through. */
    var clear by mutableStateOf(false)

    /** The day that is read, once its name has gone under the row. */
    var day by mutableStateOf<String?>(null)
}

internal val LocalTopCover = staticCompositionLocalOf { TopCover() }
