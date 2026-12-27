package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.screens.chats.OldChatsRoute
import app.zerohead.mobile.shell.Here

@Composable
internal fun OldChatsLink(here: Here) {
    Button("Old chats") { here.go(OldChatsRoute) }
}
