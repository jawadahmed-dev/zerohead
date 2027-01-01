package app.zerohead.mobile.screens.data

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.desktop.plate
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.AgentsHold
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.Sections
import app.zerohead.mobile.theme.Zh

/**
 * Over every screen while no agent may start, with the reason. On the computer itself it has the way
 * out too. Everywhere else it is only said, because the computer takes that from nobody else.
 */
@Composable
internal fun HoldBanner(computer: Computer, levels: Levels, sections: Sections, inCompany: Boolean) {
    FollowData(computer, sections, inCompany)
    val holds = rememberLive(computer, "your-data/holds", YourDataChanges::holds, ask = levels.hasYourData) { computer.yourData.holds() }
    val all = holds.value.orEmpty()
    if (all.isEmpty()) return
    val beside = LocalDesk.current != null && LocalPlaces.current?.now?.here == true
    val account = LocalDesk.current?.data?.account?.takeIf { it.email != null }
    var ending by remember { mutableStateOf<AgentsHold?>(null) }
    var taking by remember { mutableStateOf<AgentsHold?>(null) }
    val desk = Zh.desk
    Column((if (desk) Modifier.plate() else Modifier.background(Zh.colors.hover)).semantics { liveRegion = LiveRegionMode.Polite }) {
        for (hold in all) Beside(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.padding(end = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Lucide.PauseCircle, size = 16.dp, color = Zh.colors.textSecondary)
                Column(Modifier.weight(1f, fill = false)) {
                    Text(holdWords(hold, beside), style = Zh.type.small.copy(fontSize = 12.5.sp))
                    if (!beside && mayRelease(hold)) Note("You can let them work again in zerohead on that computer.")
                    if (hold.reason == "elsewhere") Note(backWords(hold, beside, account != null))
                }
            }
            if (beside) when {
                mayRelease(hold) -> Button("Let them work…") { ending = hold }
                hold.reason == "elsewhere" && account != null -> Button("Run them here again…") { taking = hold }
                hold.reason == "elsewhere" -> LocalPlaces.current?.manage?.let { Button("Sign in", onClick = it) }
                hold.reason == "restored" -> Button("What is left to do") { sections.start(Section.SETTINGS, ChecklistRoute) }
                hold.reason == "export" -> Button("Show") { sections.start(Section.SETTINGS, SettingsRoute("general", "your-data")) }
            }
        }
        if (!desk) Hairline(Modifier.fillMaxWidth())
    }
    taking?.let { hold ->
        ConfirmSheet("Run your agents here again?", takeBackWords(hold.detail), "It is off there. Run them here", { taking = null }, out = "Not yet") {
            // In the account this computer takes the place of the other one, which ends the hold.
            checkNotNull(account) { "Sign in on this app first." }.letIn(computer)
            holds.refresh()
            taking = null
        }
    }
    ending?.let { hold ->
        ConfirmSheet(
            "Let your agents work again?", "Work that waits goes on at once" + if (all.size > 1) ", unless something else still holds it." else ".",
            "Let them work", { ending = null },
        ) {
            holds.value = computer.yourData.release(hold.reason)
            ending = null
        }
    }
}
