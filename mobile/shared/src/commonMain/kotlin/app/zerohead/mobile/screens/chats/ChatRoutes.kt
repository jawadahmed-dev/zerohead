package app.zerohead.mobile.screens.chats

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object ChatsRoute

/** A bot's main chat or one of its threads: [task] is the conversation. [bot] is its name until it is loaded. */
@Serializable data class ChatRoute(val task: String, val bot: String)
@Serializable data object OldChatsRoute
@Serializable data class OldChatRoute(val id: String)

fun NavGraphBuilder.chatScreens(here: Here) {
    screen<ChatsRoute>(null) { ChatsScreen(here) }
    screen<ChatRoute>(null) { entry -> entry.toRoute<ChatRoute>().let { ChatScreen(here, it.task, it.bot) } }
    notHere<OldChatsRoute>(here, "Old chats", null)
    notHere<OldChatRoute>(here, "Old chat", null)
}
