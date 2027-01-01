package app.zerohead.mobile.screens.more

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object MoreRoute

/** On a phone, everything that is not in the bar. A window has it in a menu. */
fun NavGraphBuilder.moreScreens(here: Here) {
    screen<MoreRoute> { MoreScreen(here) }
}
