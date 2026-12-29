package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.platform.PhoneRecording
import app.zerohead.mobile.platform.rememberPhoneMicrophone
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Records on the phone, transcribes on the computer, then inserts the words into the field. */
@Composable
fun DictateButton(here: Here, enabled: Boolean = true, onText: (String) -> Unit) {
    val microphone = rememberPhoneMicrophone() ?: return
    val api = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    val currentText = rememberUpdatedState(onText)
    val scope = rememberCoroutineScope()
    var job by remember(api) { mutableStateOf<Job?>(null) }
    var recording by remember(api) { mutableStateOf<PhoneRecording?>(null) }
    var started by remember(api) { mutableStateOf<TimeSource.Monotonic.ValueTimeMark?>(null) }
    var seconds by remember(api) { mutableStateOf(0) }
    var processing by remember(api) { mutableStateOf(false) }
    var opening by remember(api) { mutableStateOf(false) }
    app.zerohead.mobile.desktop.HoldRestart { opening || recording != null || processing }
    var progress by remember(api) { mutableStateOf(0) }
    var problem by remember(api) { mutableStateOf<String?>(null) }
    var setup by remember(api) { mutableStateOf(false) }

    fun cancel() {
        job?.cancel()
        recording?.cancel()
        recording = null
        started = null
        processing = false
        opening = false
    }

    fun finish() {
        val active = recording ?: return
        val duration = started?.elapsedNow()?.inWholeSeconds?.toInt()?.coerceIn(0, 300) ?: 0
        recording = null
        started = null
        processing = true
        progress = 0
        job = scope.launch {
            try {
                val transcript = api.transcribe(active.stop(), duration) { progress = it }
                if (transcript.isNotEmpty()) currentText.value(transcript)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                problem = error.words("The recording could not be transcribed.")
            } finally {
                active.cancel()
                processing = false
            }
        }
    }

    DisposableEffect(api) { onDispose { cancel() } }
    LifecycleResumeEffect(api) {
        onPauseOrDispose { if (recording != null) cancel() }
    }
    LaunchedEffect(recording) {
        while (recording != null) {
            delay(1_000)
            seconds = started?.elapsedNow()?.inWholeSeconds?.toInt() ?: 0
            if (seconds >= 300) finish()
        }
    }

    IconButton(Lucide.Mic, "Dictate", enabled = enabled && !opening && recording == null && !processing) {
        if (opening) return@IconButton
        problem = null
        opening = true
        job = scope.launch {
            try {
                check(here.computer.rpc.state.value is ConnectionState.Connected) {
                    "Not connected to zerohead. Reconnect and try again."
                }
                if (!api.voiceReady()) {
                    setup = true
                } else {
                    recording = microphone.start()
                    seconds = 0
                    started = TimeSource.Monotonic.markNow()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                problem = error.words("The microphone could not be started.")
            } finally {
                opening = false
            }
        }
    }
    if (recording != null) {
        Sheet("Voice dictation active", { cancel() }, out = { PlainButton("Cancel dictation", onClick = { cancel() }) },
            main = { MainButton("Stop dictation", onClick = { finish() }) }) {
            Note("Recording… ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}")
        }
    }
    if (processing) {
        Sheet("Transcribing recording", { cancel() }, out = { PlainButton("Cancel transcription", onClick = { cancel() }) }) {
            Note(if (progress < 100) "Uploading… $progress%" else "Transcribing…")
        }
    }
    if (setup) {
        Sheet("Set up voice dictation", { setup = false }, main = {
            MainButton("Voice settings") { setup = false; here.sections.open(Section.SETTINGS, SettingsRoute("tools")) }
        }) { Note("Set up voice dictation on your computer to turn recordings into text.") }
    }
    problem?.let { words ->
        Sheet("Dictation", { problem = null }, out = { PlainButton("Dismiss") { problem = null } }) { Note(words) }
    }
}
