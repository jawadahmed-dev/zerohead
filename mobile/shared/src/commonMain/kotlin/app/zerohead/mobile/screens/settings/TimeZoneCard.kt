package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.lib.matchingZones
import app.zerohead.mobile.lib.zoneWords
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

@Composable
internal fun TimeZoneCard(here: Here) {
    val settings = rememberLive(here.computer, here.key("instance-settings"), InstallChanges::settings) { here.computer.settings.limits() }
    var open by remember { mutableStateOf(false) }
    Loaded(settings, "Reading your time zone…") { current ->
        val now = here.all.now
        val chosen = current.timeZone.takeIf { current.timeZoneSource == "chosen" }
        val value = zoneWords(current.timeZone, now)
        SettingLine("Time zone", "Your agents use this time when they write. New routines start in this zone. Existing routines keep theirs.",
            if (chosen == null) "Automatic, $value" else value, {
                Button("Change", Modifier.semantics { contentDescription = "Change time zone" }) { open = true }
            })
        if (open) {
            val work = rememberWork()
            var search by remember { mutableStateOf("") }
            var pick by remember { mutableStateOf(chosen) }
            val names = remember(search, chosen) {
                val matches = matchingZones(search)
                if (chosen != null && chosen in matches) listOf(chosen) + (matches - chosen) else matches
            }
            Sheet("Time zone", { open = false }, busy = work.busy, error = work.error,
                out = { PlainButton("Cancel", enabled = !work.busy) { open = false } },
                main = {
                    MainButton("Save", enabled = pick != chosen && !work.busy) {
                        work.run {
                            settings.value = here.computer.settings.chooseTimeZone(pick)
                            settings.refresh()
                            open = false
                        }
                    }
                },
            ) {
                Input(search, { search = it }, "Search time zones", placeholder = "Search by city or name", enabled = !work.busy,
                    onGo = { names.singleOrNull()?.let { pick = it } })
                Choice("Automatic", zoneWords(current.automaticTimeZone, now), pick == null, enabled = !work.busy) { pick = null }
                if (names.isEmpty()) Note("No time zone matches. Try another city.")
                key(search) {
                    LazyColumn(Modifier.heightIn(max = 300.dp).selectableGroup()) {
                        items(names, key = { it }) { name ->
                            Choice(zoneWords(name, now), name.takeUnless { it == "UTC" }, pick == name, enabled = !work.busy) { pick = name }
                        }
                    }
                }
            }
        }
    }
}
