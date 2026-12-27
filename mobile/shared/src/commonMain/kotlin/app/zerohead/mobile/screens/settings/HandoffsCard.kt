package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.CompanySettingsChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.HandoffPair
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.shell.Here

private val modes = listOf(
    Triple("off", "Off", "Agents do not ask each other for work."),
    Triple("team", "Its team", "An agent may ask the agents below it and in its own team. Before it asks any other agent, you are asked."),
    Triple("company", "Anyone in the company", "An agent may ask any other agent, and you are not asked."),
)
private const val CONFLICT = "This was changed on another device. You see it as it is now. Choose again if you still want to."

@Composable
internal fun HandoffsCard(here: Here) {
    val data = rememberLive(here.computer, here.key("handoff-settings"), CompanySettingsChanges::handoffs) { here.api.settings.handoffs() }
    val work = rememberWork()
    var removing by remember(here.company.id) { mutableStateOf<HandoffPair?>(null) }
    SettingsCard("Agents that ask each other", Lucide.Handshake) {
        Loaded(data) { current ->
            Text("An agent can give another one work and get the result back. Whom may it ask without your yes?")
            for ((id, label, detail) in modes) {
                Choice(label, detail, current.mode == id, !work.busy) {
                    if (id != current.mode) work.run {
                        try {
                            data.value = here.api.settings.configureHandoffs(current.revision, mode = id)
                        } catch (error: ApiError) {
                            if (error.code != "conflict") throw error
                            data.refresh()
                            error(CONFLICT)
                        }
                    }
                }
            }
            Note("You are always asked before work goes to your own script or web service, when an agent with low trust asks, and for an agent that works on its own. Whatever you choose, an outside action through zerohead in such work waits for your approval.")
            Label("Always allowed")
            if (current.pairs.isEmpty()) Note("Nobody yet. An agent is added when you answer its question with Always allow.")
            else {
                if (current.mode == "off") Note("These do not count while this is off.")
                current.pairs.forEach { pair ->
                    Beside {
                        Text("${here.all.nameOf(pair.fromId)} may ask ${here.all.nameOf(pair.toId)}")
                        PlainButton("Remove", enabled = !work.busy) { removing = pair }
                    }
                }
            }
            Label(if (current.paused) "Paused" else "Pause all")
            if (current.paused) {
                val held = when (current.held) {
                    0 -> "Its results wait until you resume."
                    1 -> "1 result waits for you to resume."
                    else -> "${current.held} results wait for you to resume."
                }
                Note("No agent asks another one now. Work that was under way goes on to its end. $held")
            } else Note("No agent can ask another one. Work under way goes on to its end, and its results wait until you resume.")
            Button(if (current.paused) "Resume" else "Pause all", enabled = !work.busy) {
                work.run {
                    try {
                        data.value = here.api.settings.configureHandoffs(current.revision, paused = !current.paused)
                    } catch (error: ApiError) {
                        if (error.code != "conflict") throw error
                        data.refresh()
                        error(CONFLICT)
                    }
                }
            }
            Trouble(work.error)
            removing?.let { pair ->
                val from = here.all.nameOf(pair.fromId)
                val to = here.all.nameOf(pair.toId)
                ConfirmSheet("Ask you again before $from asks $to?",
                    "$from may no longer ask $to by itself. Work that was started already goes on.",
                    "Remove", { removing = null }, calm = true,
                ) {
                    try {
                        data.value = here.api.settings.revokeHandoff(current.revision, pair)
                        removing = null
                    } catch (error: ApiError) {
                        if (error.code != "conflict") throw error
                        data.refresh()
                        error(CONFLICT)
                    }
                }
            }
        }
    }
}
