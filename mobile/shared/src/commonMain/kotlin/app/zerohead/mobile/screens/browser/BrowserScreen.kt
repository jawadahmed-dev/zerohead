package app.zerohead.mobile.screens.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.browser
import app.zerohead.mobile.data.words
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.MoreButton
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.lib.PageInputs
import app.zerohead.mobile.lib.pageAddress
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Empty
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.parts.Tabs
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel

/**
 * The bots' browser, live (`BrowserViewerDrawer`). Anyone can watch. After taking over a finger is the
 * mouse, until the owner hands it back. Leaving the screen does neither: the browser stays his.
 */
@Composable
internal fun BrowserScreen(here: Here, bot: String?) {
    val live = rememberBrowser(here)
    val session = live.value?.firstOrNull()
    val work = rememberWork()
    var menu by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val mine = session?.mine == true
    val desk = Zh.desk

    // One goes out at a time, in the order they were done. What waits is dropped when one fails.
    val inputs = remember(here.api) { PageInputs() }
    val more = remember(here.api) { Channel<Unit>(Channel.CONFLATED) }
    val send: (PageInput) -> Unit = { inputs.add(it); more.trySend(Unit) }
    LaunchedEffect(here.api, mine) {
        inputs.clear()
        if (mine) for (signal in more) while (true) {
            val input = inputs.next() ?: break
            try {
                here.api.browser.input(input)
                trouble = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                inputs.clear()
                trouble = error.words("Browser input failed.")
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Zh.colors.page).statusBarsPadding()) {
        // A phone on its side has no height for a row of its own.
        val flat = !desk && maxHeight < 480.dp && maxWidth >= 560.dp
        if (session != null && !desk && !flat) {
            PhoneBrowser(here, bot, session, work, work.error ?: trouble, send, { work.run { live.value = listOf(here.api.browser.takeOver()) } }, { returning = true }, { stopping = true })
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconButton(Lucide.ArrowLeft, "Back", onClick = here::back)
                Column(Modifier.weight(1f)) {
                    if (session == null) Text(if (desk) "Managed browser" else "The browser", style = Zh.type.strong)
                    else {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Dot(session.tone())
                            Text(session.words(), style = Zh.type.strong, color = if (session.asked) Zh.colors.light else Zh.colors.text)
                        }
                        Note(listOfNotNull(session.holder(here, bot), tabWords(session)).joinToString(" · "))
                    }
                }
                if (flat && mine) TurnButtons(send)
                if (session != null) {
                    if (mine) OutlineButton("Hand back", enabled = !work.busy) { returning = true }
                    else if (session.active || session.asked) MainButton(if (work.busy) "Taking over…" else "Take over", enabled = !work.busy) {
                        work.run { live.value = listOf(here.api.browser.takeOver()) }
                    }
                    if (desk) {
                        PlainButton("Stop browser", icon = Lucide.Square) { stopping = true }
                        if (mine) MoreButton("More for the browser", listOf(Act("Send Esc to the page", Lucide.CornerDownLeft) { send(PageInput.Press("Escape")) }))
                    } else Box {
                        IconButton(Lucide.Ellipsis, "More for the browser") { menu = true }
                        if (menu) Menu("More for the browser", { menu = false }) {
                            MenuItem("Stop browser", { menu = false; stopping = true }, Lucide.Square)
                        }
                    }
                }
            }
            Hairline()
            if (session == null) {
                Box(Modifier.padding(Sides)) {
                    val problem = live.error
                    if (problem != null) Failed(problem, onRetry = live::refresh)
                    else if (!live.settled) Loading("Looking for the browser…")
                    else Empty("The browser is closed", "It opens again when an agent uses it.", Lucide.Globe)
                }
                return@Column
            }
            if (session.asked) Column(Modifier.background(Zh.colors.hover).fillMaxWidth().padding(horizontal = Sides, vertical = 9.dp)) {
                Text(session.asking(here, bot))
                Note(PAUSED_UNTIL_BACK)
            }
            if (session.tabs.size > 1 && !flat) Tabs(
                session.tabs.mapIndexed { index, tab ->
                    val name = tab.title.trim().ifEmpty { tab.url }.ifEmpty { "Tab ${index + 1}" }
                    Option(tab.id, if (name.length > 28) name.take(27) + "…" else name) to null
                },
                session.tabs.firstOrNull { it.active }?.id.orEmpty(),
                { id ->
                    // The page of the other tab opens in this one.
                    val tab = session.tabs.first { it.id == id }
                    if (mine && !tab.active && Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(tab.url)) send(PageInput.Go(tab.url))
                },
                Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp),
            )
            if (mine && !flat) AddressRow(session.url.orEmpty(), send)
            else if (!mine) session.url?.let { Text(it, Modifier.padding(horizontal = Sides, vertical = 7.dp), Zh.type.small, Zh.colors.textMuted, maxLines = 1) }
            (work.error ?: trouble)?.let { Alert(it, Modifier.padding(horizontal = Sides, vertical = 6.dp)) }
            BrowserStage(here, session, Modifier.weight(1f).fillMaxWidth(), send, flat)
            if (mine && !desk) TypeRow(send, flat)
        }
    }
    if (stopping) ConfirmSheet("Stop the browser?", "Stop this company's managed Chromium process now? Open tabs will close.",
        "Stop browser", { stopping = false }, calm = true) {
        here.api.browser.stop()
        live.value = emptyList()
        stopping = false
        here.back()
    }
    if (returning) {
        var note by remember { mutableStateOf("") }
        val giving = rememberWork()
        Sheet("Hand back control?", { returning = false }, "The agent goes on from the page as it is now.", busy = giving.busy, error = giving.error,
            out = { PlainButton("Not now", enabled = !giving.busy) { returning = false } },
            main = {
                MainButton(if (giving.busy) "Handing back…" else "Hand back control", enabled = !giving.busy) {
                    giving.run {
                        val after = here.api.browser.handBack(note)
                        live.value = listOf(after).filter { it.active || it.takeover != "none" }
                        here.all.inbox.refresh()
                        returning = false
                    }
                }
            },
        ) {
            Field("Note for the agent (optional)") {
                Input(note, { note = it }, "Note for the agent (optional)", placeholder = "Signed in, continue", rows = 2, enabled = !giving.busy)
            }
        }
    }
}

@Composable
private fun TurnButtons(send: (PageInput) -> Unit) {
    IconButton(Lucide.ArrowLeft, "Back in the page") { send(PageInput.Turn("back")) }
    IconButton(Lucide.ArrowRight, "Forward") { send(PageInput.Turn("forward")) }
    IconButton(Lucide.RotateCw, "Reload") { send(PageInput.Turn("reload")) }
}

@Composable
internal fun AddressRow(url: String, send: (PageInput) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
) {
    // Another page replaces what stands here, also what he had begun to type.
    var typed by remember(url) { mutableStateOf(url) }
    TurnButtons(send)
    Input(typed, { typed = it }, "Browser URL", Modifier.weight(1f), placeholder = "https://example.com",
        options = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        onGo = { pageAddress(typed)?.let { send(PageInput.Go(it)) } })
}

/** The phone has no keys of its own, so what he writes here goes into the field he pressed in the page. */
@Composable
internal fun TypeRow(send: (PageInput) -> Unit, flat: Boolean) = Column(
    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp),
) {
    // Not kept anywhere: it may be a password.
    var text by remember { mutableStateOf("") }
    val hidden = remember { TextFieldState() }
    var hide by remember { mutableStateOf(false) }
    val type: () -> Unit = {
        val all = if (hide) hidden.text.toString() else text
        if (all.isNotEmpty()) send(PageInput.Type(all))
        text = ""
        hidden.clearText()
    }
    val label = "Type into the page"
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (hide) PasswordInput(hidden, label, go = ImeAction.Send, onGo = type)
            else Input(text, { text = it }, label, placeholder = "Press a field, then type here",
                options = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send), onGo = type)
        }
        IconButton(if (hide) Lucide.Eye else Lucide.EyeOff, if (hide) "Show what I type" else "Hide what I type") {
            hide = !hide
            text = ""
            hidden.clearText()
        }
        IconButton(Lucide.Send, "Type", onClick = type)
        if (flat) Keys(send)
    }
    if (!flat) Row(verticalAlignment = Alignment.CenterVertically) { Keys(send) }
}

@Composable
private fun Keys(send: (PageInput) -> Unit) {
    PlainButton("Enter") { send(PageInput.Press("Enter")) }
    PlainButton("Delete") { send(PageInput.Press("Backspace")) }
    PlainButton("Tab") { send(PageInput.Press("Tab")) }
}
