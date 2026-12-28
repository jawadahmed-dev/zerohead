package app.zerohead.mobile.screens.browser

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

/** The bots' browser, over the whole display. [bot] is the name to say when the computer names nobody. */
@Serializable data class BrowserRoute(val bot: String? = null)

fun NavGraphBuilder.browserScreens(here: Here) {
    screen<BrowserRoute>(whole = true) { BrowserScreen(here, it.toRoute<BrowserRoute>().bot) }
}
