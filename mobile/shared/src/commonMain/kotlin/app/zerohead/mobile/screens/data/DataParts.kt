package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.LocalMainKey
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Text
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun Lines(all: List<String>) = Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(6.dp)) { for (one in all) Text(one) }

@Composable
internal fun NameAndPath(name: String, path: String) = Column(Modifier.padding(top = 8.dp)) {
    Text(name)
    SelectionContainer { Note(path) }
}

/**
 * Around a dialog's main button that stops or deletes something, where one dialog follows another:
 * Ctrl+Enter, still held from the one before, does nothing here. The button itself has to be pressed.
 */
@Composable
internal fun OnlyByPressing(button: @Composable () -> Unit) = CompositionLocalProvider(LocalMainKey provides null) { button() }

/**
 * [close] once [ready]. The second click of a double click on what opened a dialog can fall beside it, and
 * would close it again before anybody read it. A dialog keeps the first function it is given, so this one
 * looks each time.
 */
@Composable
internal fun closing(ready: Boolean, close: () -> Unit): () -> Unit {
    val now by rememberUpdatedState(ready)
    val does by rememberUpdatedState(close)
    return remember { { if (now) does() } }
}

/** False for a second, so that a key held from the dialog before cannot press the first button of this one. */
@Composable
internal fun afterAMoment(): Boolean {
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1.seconds)
        ready = true
    }
    return ready
}
