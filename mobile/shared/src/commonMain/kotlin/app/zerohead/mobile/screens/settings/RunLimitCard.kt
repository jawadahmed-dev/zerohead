package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.lib.runLimitValue
import app.zerohead.mobile.model.InstanceSettings
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

internal data class RunLimit(val value: Int, val default: Int, val min: Int, val max: Int, val source: String)

@Composable
internal fun RunLimitCard(
    here: Here,
    title: String,
    icon: ImageVector,
    label: String,
    note: String,
    interval: String,
    field: String,
    flag: String,
    variable: String,
    read: (InstanceSettings) -> RunLimit,
    usage: (@Composable (Int) -> Unit)? = null,
) {
    val settings = rememberLive(here.computer, here.key("instance-settings"), InstallChanges::settings) { here.computer.settings.limits() }
    val work = rememberWork()
    SettingsCard(title, icon) {
        Loaded(settings, "Loading this setting.") { current ->
            val limit = read(current)
            var draft by rememberSaveable(limit.value, limit.source) { mutableStateOf(limit.value.toString()) }
            var problem by remember(limit) { mutableStateOf<String?>(null) }
            val override = when (limit.source) {
                "flag" -> "$flag flag"
                "env" -> "$variable environment variable"
                else -> null
            }
            val readOnly = !here.levels.hasRemoteSettings || override != null
            if (readOnly) {
                val unit = if (limit.value == 1) "run" else "runs"
                val source = when (limit.source) {
                    "default" -> " (default)"
                    "setting" -> " (saved)"
                    else -> ""
                }
                Text("${limit.value} $unit $interval$source")
            } else {
                val save: () -> Unit = {
                    val value = runLimitValue(draft, limit.min, limit.max)
                    if (value == null) {
                        problem = "Enter a whole number from ${limit.min} to ${limit.max}."
                    } else if (value != limit.value) {
                        work.run {
                            settings.value = here.computer.settings.saveLimit(field, value)
                            settings.refresh()
                        }
                    }
                }
                Field(label, error = problem) {
                    Input(draft, { draft = it; problem = null }, label, enabled = !work.busy,
                        options = KeyboardOptions(keyboardType = KeyboardType.Number), onGo = save)
                }
                Button(if (work.busy) "Saving…" else "Save", kind = ButtonKind.PRIMARY, enabled = !work.busy && draft.trim() != limit.value.toString(), onClick = save)
            }
            val range = if (readOnly) "allowed range: " else ""
            Note("Default is ${limit.default} ($range${limit.min}–${limit.max}). $note")
            override?.let { Note("Overridden by the $it for this server process. The saved setting cannot be changed while this override is active.") }
            if (!here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
            Trouble(work.error)
            usage?.invoke(limit.value)
        }
    }
}
