package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

/** How long one run may take. One that has started keeps the limit it started with. */
@Composable
internal fun RunMinutesCard(here: Here) = RunLimitCard(
    here,
    title = "Time limit of one run",
    label = "Minutes one run may take",
    note = "A run is stopped at the limit. A new limit counts for runs that start after you save it.",
    unit = { if (it == 1) "minute" else "minutes" },
    field = "run_minutes",
    flag = "--run-timeout-s",
    variable = "ZEROHEAD_RUN_TIMEOUT_S",
    read = { RunLimit(it.runMinutes, it.defaultRunMinutes, it.minRunMinutes, it.maxRunMinutes, it.runMinutesSource) },
)

@Composable
internal fun ContinueByItselfCard(here: Here) {
    val settings = rememberLive(here.computer, here.key("instance-settings"), InstallChanges::settings) { here.computer.settings.limits() }
    val work = rememberWork()
    Loaded(settings, "Loading this setting.") { current ->
        val on = current.continueAfterTimeLimit
        Switch("Continue by itself when time runs out", on, { next ->
            work.run {
                settings.value = here.computer.settings.continueByItself(next)
                settings.refresh()
            }
        }, note = if (on) "On: a task that runs out of time goes on once by itself. After that you are asked in the Inbox."
            else "Off: when a task runs out of time, you are asked in the Inbox.",
            enabled = here.levels.hasRemoteSettings && !work.busy)
        Trouble(work.error)
    }
}
