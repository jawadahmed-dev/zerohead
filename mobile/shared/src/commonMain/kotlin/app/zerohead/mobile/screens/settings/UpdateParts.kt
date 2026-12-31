package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.AppUpdate
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.canApply
import app.zerohead.mobile.lib.inProgress
import app.zerohead.mobile.lib.updateModes
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.QuietButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.theme.Zh

/**
 * Whether this app may update that computer's zerohead. A phone never does. The desktop app does it
 * locally or on a computer that accepts remote changes.
 */
@Composable
internal fun mayUpdate(levels: Levels): Boolean = LocalDesk.current != null && (LocalPlaces.current?.now?.here == true || levels.hasRemoteSettings)

/** The three modes and the two buttons. Each press is sent once. */
@Composable
internal fun UpdateControls(computer: Computer, live: Live<UpdateStatus>, status: UpdateStatus) {
    val work = rememberWork()
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.selectableGroup().semantics { contentDescription = "How zerohead updates" }) {
        for ((mode, words) in updateModes) Choice(words.first, words.second, status.mode == mode, enabled = !work.busy) {
            if (status.mode != mode) work.run { live.value = computer.install.updateMode(mode) }
        }
    }
    Actions {
        if (status.canApply()) MainButton("Update now", enabled = !work.busy) { asking = true }
        OutlineButton("Check now", enabled = !work.busy && !status.inProgress()) { work.run { live.value = computer.install.checkForUpdate() } }
    }
    Trouble(work.error)
    if (asking) UpdateSheet(computer, live, status, work) { asking = false }
}

/** What an update does, and what is new in it, before it starts. */
@Composable
private fun UpdateSheet(computer: Computer, live: Live<UpdateStatus>, status: UpdateStatus, work: Work, close: () -> Unit) = Sheet(
    "Update zerohead to ${status.available}?", close, large = status.availableNotes.isNotEmpty(), busy = work.busy, error = work.error,
    out = { PlainButton("Go back", enabled = !work.busy, onClick = close) },
    main = {
        MainButton("Update now", enabled = !work.busy) {
            work.run {
                live.value = computer.install.update()
                close()
            }
        }
    },
) {
    TicketText("zerohead downloads ${status.available}, holds new runs until the runs going end (none is cut short), and restarts.")
    if (status.availableNotes.isNotEmpty()) ReleaseNotes(status.availableNotes)
}

private const val PUT_AWAY = "zerohead.update_notice_dismissed"

@Composable
internal fun AppUpdateRow(settings: Boolean) {
    val desk = LocalDesk.current ?: return
    val update = desk.system.appUpdate ?: return
    if (update is AppUpdate.Service) return
    // Nothing to do about these, so only who looks for them sees them.
    if (!settings && (update is AppUpdate.Preparing || update is AppUpdate.Again)) return
    val row = if (settings) Modifier else Modifier.background(Zh.colors.hover).padding(horizontal = 16.dp, vertical = 5.dp)
    Row(row.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        when (update) {
            is AppUpdate.Package -> {
                Text("zerohead ${update.version} is ready to install.", Modifier.weight(1f), Zh.type.small)
                PlainButton("Not now", onClick = update.later)
                QuietButton("Download", onClick = update.download)
            }
            is AppUpdate.Ready -> {
                Text("A new version of the app is ready. The app restarts by itself when you pause.", Modifier.weight(1f), Zh.type.small)
                QuietButton("Restart now", enabled = desk.canRestart) { if (desk.canRestart) update.restart() }
            }
            is AppUpdate.Preparing -> Text("The app is getting its own update to ${update.version}. You can go on working.", Modifier.weight(1f), Zh.type.small)
            is AppUpdate.Again -> Text("The app could not open zerohead ${update.version} on this computer. It stays as it is and tries again later.", Modifier.weight(1f), Zh.type.small)
            is AppUpdate.ByHand -> {
                Text(byHandWords(update, desk.keys.mac), Modifier.weight(1f), Zh.type.small)
                PlainButton("Not now", onClick = update.later)
                // To move the app is enough there.
                if (update.why != AppUpdate.Why.READ_ONLY) QuietButton("Download", onClick = update.download)
            }
            is AppUpdate.NoRoom -> Told("zerohead ${update.version} is out, and it could not be saved on the disk. Look whether the disk is full. The app tries it again tomorrow.", update.later)
            is AppUpdate.NotPlaced -> Told("zerohead ${update.version} could not be put in place when the app was closed. It is tried again. Before you quit the app, close what you opened from it.", update.later)
            is AppUpdate.HeldBack -> Told("The app waits for ${update.name}, where zerohead is still ${update.version}. Open it and update zerohead there, and the app follows.", update.later)
            is AppUpdate.Service -> Unit
        }
    }
}

@Composable
private fun RowScope.Told(words: String, later: () -> Unit) {
    Text(words, Modifier.weight(1f), Zh.type.small)
    PlainButton("OK", onClick = later)
}

private fun byHandWords(update: AppUpdate.ByHand, mac: Boolean) = when (update.why) {
    AppUpdate.Why.READ_ONLY -> "zerohead ${update.version} is out. The app cannot update itself where it is, because nothing can be changed there. ${if (mac) "Move it to Applications" else "Move it to a folder of your own"} and open it there."
    AppUpdate.Why.FOLDER -> "zerohead ${update.version} is out. The app cannot update itself, because your account may not change the folder it is in. Download it, or ask whoever set up this computer."
    AppUpdate.Why.DISK -> "zerohead ${update.version} is out. The app cannot update itself on the disk it is on. Download it instead."
    AppUpdate.Why.COPY -> "zerohead ${update.version} is out. This copy of the app cannot update itself. Download it instead."
    AppUpdate.Why.FAILED -> "zerohead ${update.version} did not work on this computer, so the app stays as it is. You can download it and try it yourself."
}

/** A virus scanner can take a program out of the app, and then it is never updated, or cannot sign. */
@Composable
internal fun BrokenApp() {
    val repair = LocalDesk.current?.system?.repairApp ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("A part of the app is missing. Download the app and install it again. Your companies stay as they are.", Modifier.weight(1f), Zh.type.small)
        QuietButton("Download", onClick = repair)
    }
}

/** One calm line at the top for a version that waits, until it is put away. Only in the mode that tells and does not act. */
@Composable
internal fun UpdateLine(computer: Computer, levels: Levels) {
    val desk = LocalDesk.current ?: return
    if (desk.system.portableTrial) return
    val store = desk.settings
    AppUpdateRow(settings = false)
    val live = rememberLive(computer, "update-status", InstallChanges::updates) { computer.install.updates() }
    var gone by remember(store) { mutableStateOf(store.get(PUT_AWAY)) }
    var open by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val work = rememberWork()
    val status = live.value ?: return
    val behind = (desk.system.appUpdate as? AppUpdate.Service)?.takeIf { LocalPlaces.current?.now?.here == true && status.mode != "auto" }
    val version = status.available ?: behind?.version ?: return
    if ((status.mode != "notify" && behind == null) || status.inProgress() || !status.canUpdate || gone == version) return
    Column(Modifier.background(Zh.colors.hover).semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(work.error ?: "zerohead $version is available.", Modifier.weight(1f), Zh.type.small)
            if (status.availableNotes.isNotEmpty()) PlainButton("What’s new", icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
            if (mayUpdate(levels)) QuietButton(if (status.available == null) "Check now" else "Update", enabled = !work.busy) {
                if (status.available == null) work.run { live.value = computer.install.checkForUpdate() } else asking = true
            }
            IconButton(Lucide.X, "Put away the notice for $version") {
                store.set(PUT_AWAY, version)
                gone = version
            }
        }
        if (open) Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) { ReleaseNotes(status.availableNotes) }
        Hairline(Modifier.fillMaxWidth())
    }
    if (asking) UpdateSheet(computer, live, status, work) { asking = false }
}
