package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.agentTools
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.lib.offersSignIn
import app.zerohead.mobile.lib.signInAdvice
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.SettingsHarnessResult
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/**
 * Signing in to an agent tool of the computer, from the phone (`ToolSignIn`). The tool gives a page
 * that opens on any device. Every state comes from the computer, so [refresh] asks for it again.
 */
@Composable
internal fun ToolSignIn(computer: Computer, info: HarnessInfo, refresh: () -> Unit) {
    var answer by remember(info) { mutableStateOf<HarnessInfo?>(null) }
    val current = answer ?: info
    val going = current.signingIn
    val state = going?.state
    var code by remember(info.harness) { mutableStateOf("") }
    HoldRestart { code.isNotBlank() }
    val work = rememberWork()
    val uri = LocalUriHandler.current
    val waits = state != null && state != "failed"
    LaunchedEffect(waits) {
        while (waits) {
            delay(1000)
            refresh()
        }
    }
    if (going == null && !offersSignIn(current)) return
    if (!current.canSignIn) {
        signInAdvice(current)?.let { Note(it) }
        return
    }
    val api = computer.agentTools
    val act: (suspend () -> SettingsHarnessResult) -> Unit = { call -> work.run { answer = call().harness; refresh() } }
    val cancel: @Composable () -> Unit = {
        PlainButton("Cancel", enabled = !work.busy) { act { api.cancelSignIn(current.harness) } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            going == null || state == "failed" -> {
                val missing = current.check?.signIn == "not_signed_in"
                Note(going?.error ?: if (missing) "${current.label} is not signed in, so your bots cannot answer with it yet."
                    else "${current.label} cannot say whether it is signed in. Sign in if you never did.")
                Button(if (going == null) "Sign in to ${current.label}" else "Try again", kind = if (missing || going != null) ButtonKind.PRIMARY else ButtonKind.SECONDARY, enabled = !work.busy) {
                    act { api.startSignIn(current.harness) }
                }
            }
            state == "waiting" && going.url != null -> {
                val page = going.url
                val shown = going.code
                if (shown == null) Note("Open the page and sign in with your account.")
                else {
                    Note("Open the page, sign in, and type this code there:")
                    Text(shown, style = Zh.type.field)
                    CopySetting("Copy code", shown)
                }
                Actions {
                    Button("Open the sign-in page", kind = ButtonKind.PRIMARY) { uri.openUri(page) }
                    cancel()
                }
                if (going.takesCode) {
                    val give: () -> Unit = {
                        val text = code.trim()
                        if (text.isNotEmpty()) { code = ""; act { api.giveCode(current.harness, text) } }
                    }
                    Field("If the page shows a code, paste it here.") {
                        Input(code, { code = it }, "Code from the page", enabled = !work.busy, onGo = give)
                    }
                    Button("Continue", enabled = !work.busy && code.isNotBlank(), onClick = give)
                }
                Note("This changes by itself when you are signed in.")
            }
            state == "waiting" && going.onComputer -> {
                Note("${current.label} opened its sign-in page in the browser of the computer zerohead runs on. Sign in there.")
                cancel()
                Note("This changes by itself when you are signed in.")
            }
            else -> {
                Note(if (state == "finishing") "Checking the sign-in…" else "Getting the sign-in page of ${current.label}…")
                cancel()
            }
        }
        Trouble(work.error)
    }
}
