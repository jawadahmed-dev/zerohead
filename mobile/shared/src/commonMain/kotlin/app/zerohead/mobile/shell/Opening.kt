package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.theme.Zh

/**
 * [content], and over it while a pressed notification is on its way to its place ([on]) that it is. What was open
 * before is still there and cannot be seen, scrolled or typed in: it would be gone in the middle of it.
 */
@Composable
internal fun OpeningOver(on: Boolean, computer: String, connection: ConnectionState, onRetry: () -> Unit, onStop: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(if (on) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) { content() }
        if (on) Opening(computer, connection, onRetry, onStop)
    }
}

@Composable
private fun Opening(computer: String, connection: ConnectionState, onRetry: () -> Unit, onStop: () -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }
    Back(onBack = onStop)
    Column(
        Modifier.fillMaxSize().background(Zh.colors.page).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        }.windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Notices(rememberNotice(connection), onRetry)
        Column(Modifier.weight(1f).align(Alignment.CenterHorizontally), Arrangement.Center, Alignment.CenterHorizontally) {
            Loading("Opening the notification from $computer…")
            Button("Not now", onClick = onStop)
        }
    }
}
