package app.zerohead.mobile.screens.library

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object LibraryRoute

/** The company's pages, its files and its skills in one place. A page or a skill opens over it. */
fun NavGraphBuilder.libraryScreens(here: Here) {
    screen<LibraryRoute> { LibraryScreen(here) }
}
