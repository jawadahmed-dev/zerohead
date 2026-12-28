package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.telemetry
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.TelemetryStatus
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.launch

/** One for the notice and the card in Settings, so both show a change at once. */
internal val LocalTelemetry = compositionLocalOf<Live<TelemetryStatus>?> { null }

/**
 * Says once that the computer sends usage statistics, with the way out. The computer sends nothing
 * before this was on a screen, which is why showing it is reported.
 */
@Composable
internal fun TelemetryNotice(computer: Computer, levels: Levels, telemetry: Live<TelemetryStatus>, sections: Sections) {
    if (telemetry.value?.notice != true || !levels.hasRemoteSettings) return
    val scope = rememberCoroutineScope()
    val work = rememberWork()
    LifecycleResumeEffect(computer) {
        scope.launch { val _ = runCatching { computer.telemetry.notice("shown") } }
        onPauseOrDispose {}
    }
    Column(Modifier.background(Zh.colors.hover).semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Lucide.ChartNoAxesColumn, size = 16.dp, color = Zh.colors.textSecondary)
                Text(
                    "zerohead sends usage statistics once a day: counts and a random ID, never your names, messages or files.",
                    Modifier.weight(1f), Zh.type.small.copy(fontSize = 12.5.sp),
                )
            }
            TextLink("See what is sent") { sections.open(Section.SETTINGS, SettingsRoute("general", "usage-statistics")) }
            Actions {
                Button("Turn off", enabled = !work.busy) { work.run { telemetry.value = computer.telemetry.turn(false) } }
                Button("OK", enabled = !work.busy) { work.run { telemetry.value = computer.telemetry.notice("closed") } }
            }
            Trouble(work.error)
        }
        Hairline(Modifier.fillMaxWidth())
    }
}
