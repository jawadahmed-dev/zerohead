package app.zerohead.mobile.screens.start

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

/** Another company. The first one is made in [FirstCompanyScreen], which needs no company. */
@Serializable data object NewCompanyRoute

fun NavGraphBuilder.startScreens(here: Here) {
    screen<NewCompanyRoute>(null) { NewCompanyScreen(here) }
}
