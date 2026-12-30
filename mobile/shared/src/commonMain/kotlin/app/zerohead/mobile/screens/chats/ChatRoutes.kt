package app.zerohead.mobile.screens.chats

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object ChatsRoute

/** A bot's main chat or one of its threads: [task] is the conversation. [bot] is its name until it is loaded. */
@Serializable data class ChatRoute(val task: String, val bot: String, val at: Long? = null, val focus: Boolean = false, /** The dialog for a task is open. */ val create: Boolean = false)
@Serializable data class BotPanelRoute(val agent: String, val name: String)
@Serializable data object OldChatsRoute
@Serializable data class OldChatRoute(val id: String)

fun NavGraphBuilder.chatScreens(here: Here) {
    screen<ChatsRoute> { ChatsScreen(here) }
    screen<ChatRoute>(whole = true) { entry ->
        val route = entry.toRoute<ChatRoute>()
        ChatAndTask(here, route.task) { chat -> ChatScreen(chat, route.task, route.bot, route.at, route.focus, route.create) }
    }
    screen<OldChatsRoute> { OldChatsScreen(here) }
    screen<OldChatRoute>(whole = true) { OldChatScreen(here, it.toRoute<OldChatRoute>().id) }
    screen<BotPanelRoute>(whole = true) { it.toRoute<BotPanelRoute>().let { route -> BotPanel(here, route.agent, route.name) } }
}
