package app.zerohead.mobile.screens.home

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute

fun NavGraphBuilder.homeScreens(here: Here) {
    screen<HomeRoute>("Home") { HomeScreen(here) }
}
