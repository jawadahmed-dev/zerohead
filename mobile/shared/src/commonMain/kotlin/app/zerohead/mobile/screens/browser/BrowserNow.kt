package app.zerohead.mobile.screens.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.BrowserChanges
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.browser
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.CenterLine
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** Empty while the browser is closed and nobody asked for the owner. */
@Composable
internal fun rememberBrowser(here: Here, ask: Boolean = true): Live<List<BrowserSession>> =
    rememberLive(here.computer, here.key("browser"), BrowserChanges::session, ask) { here.api.browser.sessions() }

internal fun BrowserSession.words(): String = when {
    asked -> "Takeover requested"
    mine -> "You have control"
    else -> "Managed browser active"
}

internal fun BrowserSession.tone(): Tone = if (asked) Tone.YOU else if (active) Tone.ALIVE else Tone.NONE

/** Who has it: the owner, the bot that asked, or [bot]. */
internal fun BrowserSession.holder(here: Here, bot: String?): String =
    if (mine) "You" else agentId?.let(here.all::nameOf) ?: bot ?: "An agent"

internal fun BrowserSession.asking(here: Here, bot: String?): String =
    "${holder(here, bot)} requested human takeover" + (reason?.let { ": $it" } ?: ".")

internal const val PAUSED_UNTIL_BACK = "Agent browser actions are paused until you take over and hand control back."

/** On a task and a run: that the browser is open, and the way to it. The web app folds the picture out here. */
@Composable
internal fun BrowserNow(here: Here, bot: String?) {
    val live = rememberBrowser(here)
    val session = live.value?.firstOrNull() ?: return
    val work = rememberWork()
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CenterLine {
                Dot(session.tone())
                Text(session.words(), Modifier.weight(1f), Zh.type.strong, if (session.asked) Zh.colors.light else Zh.colors.text)
            }
            Note(listOfNotNull(session.holder(here, bot), tabWords(session)).joinToString(" · "))
            if (session.asked) {
                Text(session.asking(here, bot))
                Note(PAUSED_UNTIL_BACK)
            } else session.url?.let { Note(it) }
            Actions {
                if (session.asked) {
                    MainButton(if (work.busy) "Taking over…" else "Take over", enabled = !work.busy) {
                        work.run {
                            live.value = listOf(here.api.browser.takeOver())
                            here.go(BrowserRoute(bot))
                        }
                    }
                    PlainButton("Look first") { here.go(BrowserRoute(bot)) }
                } else OutlineButton(if (session.mine) "Open the browser" else "Watch") { here.go(BrowserRoute(bot)) }
            }
            Trouble(work.error)
        }
    }
    if (session.asked) Raised(Modifier.padding(top = 14.dp)) { content() } else Card(Modifier.padding(top = 14.dp)) { content() }
}

internal fun tabWords(session: BrowserSession): String? =
    session.tabs.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "tab" else "tabs"}" }
