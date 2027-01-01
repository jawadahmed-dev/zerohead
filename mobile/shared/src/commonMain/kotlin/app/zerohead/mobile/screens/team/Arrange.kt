package app.zerohead.mobile.screens.team

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.stepped
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here

/** The owner puts the agents in another order, one place at a time: on the list of chats and on the page of the teams. */
internal class Arrange(private val here: Here, private val work: Work, private val open: MutableState<Boolean>, val can: Boolean) {
    val on: Boolean get() = can && open.value

    val error: String? get() = work.error

    fun turn() {
        open.value = !open.value
    }

    /** **Rearrange**, and **Done** while the arrows are there. Nothing on a computer that keeps no order, or for one agent. */
    @Composable
    fun Toggle(modifier: Modifier = Modifier) {
        if (can) PlainButton(if (on) "Done" else "Rearrange", modifier, onClick = ::turn)
    }

    @Composable
    fun Arrows(agent: Agent) {
        for (by in listOf(-1, 1)) {
            val next = stepped(here.all.agentList, here.all.teams.value.orEmpty(), agent, by)
            IconButton(if (by < 0) Lucide.ArrowUp else Lucide.ArrowDown, "Move ${agent.name} ${if (by < 0) "up" else "down"}", enabled = next != null && !work.busy) {
                work.run {
                    here.api.agents.arrange(next!!)
                    here.all.arranged(next)
                }
            }
        }
    }
}

@Composable
internal fun rememberArrange(here: Here): Arrange {
    val work = rememberWork()
    val open = remember(here.company.id) { mutableStateOf(false) }
    return Arrange(here, work, open, rememberLevels(here.computer).hasAgentOrder && here.all.agentList.size > 1)
}
