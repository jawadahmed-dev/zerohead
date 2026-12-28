package app.zerohead.mobile.screens.inbox

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object InboxRoute
@Serializable data class ItemRoute(val id: String)

fun NavGraphBuilder.inboxScreens(here: Here) {
    screen<InboxRoute> { InboxScreen(here) }
    screen<ItemRoute> { ItemScreen(here, it.toRoute<ItemRoute>().id) }
}
