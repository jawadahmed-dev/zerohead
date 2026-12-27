package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

@Composable
internal fun CompanyPolicy(
    here: Here,
    settings: Live<CompanySettings>,
    title: String,
    icon: ImageVector,
    content: @Composable (CompanySettings, Boolean, (JsonObjectBuilder.() -> Unit) -> Unit) -> Unit,
) {
    val work = rememberWork()
    SettingsCard(title, icon) {
        Trouble(work.error)
        Loaded(settings, "Loading this setting.") { policies ->
            content(policies, !work.busy) { patch ->
                work.run {
                    settings.value = here.api.settings.save(patch)
                    settings.refresh()
                }
            }
        }
    }
}

@Composable
internal fun PolicySwitch(
    label: String, field: String, value: Boolean, enabled: Boolean,
    set: (JsonObjectBuilder.() -> Unit) -> Unit, on: String, off: String,
) {
    Switch(label, value, { next -> set { put(field, next) } }, enabled = enabled, indicatorFirst = true)
    Note(if (value) on else off)
}
