package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.telemetry
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.LocalTelemetry
import kotlinx.coroutines.CancellationException

/** Settings → General → Usage statistics (`plan/54`): the switch, and the exact message. */
@Composable
internal fun TelemetryCard(here: Here) {
    val status = LocalTelemetry.current ?: return
    val api = here.computer.telemetry
    val work = rememberWork()
    val mayChange = here.levels.hasRemoteSettings
    var open by rememberSaveable { mutableStateOf(false) }
    var ids by remember { mutableStateOf(0) }
    SettingsCard("Usage statistics", Lucide.ChartNoAxesColumn) {
        Loaded(status, "Loading this setting.") { current ->
            Switch("Send usage statistics", current.enabled, { on -> work.run { status.value = api.turn(on) } },
                enabled = mayChange && !work.busy, indicatorFirst = true)
            Note(
                "Once a day, a small message helps us see how zerohead is used: counts of your agents, tasks and runs, which parts are set up, " +
                    "the version, your system and country, and a random ID. It never holds names, messages, memory, file paths, email addresses " +
                    "or passwords. Turning this off also deletes the ID from the computer.",
            )
            current.whyNot?.let { Note(it) }
            if (current.enabled && current.whyNot == null) {
                PlainButton("See what is sent", icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
                if (open) {
                    var message by remember { mutableStateOf<String?>(null) }
                    var problem by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(ids) {
                        try {
                            message = api.message()
                            problem = null
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            problem = error.words()
                        }
                    }
                    message?.let { Exact(it) } ?: if (problem == null) Loading("Loading.") else Unit
                    Trouble(problem)
                    if (mayChange) Actions {
                        Button("Make a new ID", enabled = !work.busy) { work.run { status.value = api.newId(); ids++ } }
                    }
                }
            }
            if (!mayChange) Note(ON_THE_COMPUTER)
            Trouble(work.error)
        }
    }
}
