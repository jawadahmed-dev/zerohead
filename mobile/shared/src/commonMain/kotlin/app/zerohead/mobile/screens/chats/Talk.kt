package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.Offer
import app.zerohead.mobile.desktop.Offers
import app.zerohead.mobile.desktop.offerKeys
import app.zerohead.mobile.desktop.pasteFiles
import app.zerohead.mobile.desktop.sendOnEnter
import app.zerohead.mobile.desktop.tabLeaves
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.insertDictation
import app.zerohead.mobile.parts.Arriving
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.Files
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.PageConversation
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.math.abs

/* What a chat and a task have in common (`plan/63`): how their messages stand and scroll, and the box below them. */

/** The most that one message can hold. */
private const val LONGEST = 64_000

/** Between two messages. */
internal val TalkGap = 12.dp

/** It stands at its newest message. The list is reversed, and its first item is what goes on now. */
internal val LazyListState.atNewest: Boolean get() = firstVisibleItemIndex <= 1 && firstVisibleItemScrollOffset < 80

internal fun LazyListItemInfo.entrySeq() = (key as? String)?.removePrefix("entry/")?.toLongOrNull()

/**
 * The messages from the bottom up. [reading]: he scrolled back. [news]: something came meanwhile. With
 * [arriving] they come over a few pictures, and while that is so ([filling]) the first ones stand at the bottom already.
 */
@Composable
internal fun ColumnScope.TalkList(
    list: LazyListState, sides: Dp, reading: Boolean, news: Boolean, over: Boolean, latest: () -> Unit,
    arriving: Arriving? = null, filling: Boolean = false,
    /** What lies over the top of the messages, and the [room] it takes there. */
    head: (@Composable () -> Unit)? = null, room: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) =
    Box(Modifier.weight(1f)) {
        // First, so that Tab comes to it before the messages.
        if (Zh.desk && head != null) Box(Modifier.zIndex(1f)) { head() }
        PageConversation(list) { UnderHead(list, room) {
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(sides, 12.dp + room, sides, 12.dp),
                reverseLayout = true, verticalArrangement = Arrangement.spacedBy(TalkGap, if (filling) Alignment.Bottom else Alignment.Top)) { if (arriving == null) content() else arriving.some(this, content) }
        } }
        if (!Zh.desk) head?.invoke()
        else {
            Bar(list, reversed = true)
            if (over) Box(Modifier.zIndex(2f)) { DropHint() }
            if (reading) OutlineButton(
                latestWords(news), Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).background(Zh.colors.page, ControlShape), icon = Lucide.ArrowDown,
            ) { latest() }
        }
    }

/** What gets the focus with a key is scrolled to below the head and not under it. Only the messages themselves, not what scrolls in one of them. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnderHead(list: LazyListState, room: Dp, content: @Composable () -> Unit) {
    if (!Zh.desk) return content()
    val covered = with(LocalDensity.current) { room.toPx() }
    val usual = LocalBringIntoViewSpec.current
    val spec = remember(list, covered, usual) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val mine = abs(containerSize - list.layoutInfo.viewportSize.height) < 1.5f && size < containerSize - covered
                return if (mine && offset < covered) offset - covered else usual.calculateScrollDistance(offset, size, containerSize)
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

private fun latestWords(news: Boolean) = if (news) "New messages" else "Back to latest"

/** On a phone it stands in the place of the box while he reads back. */
@Composable
internal fun LatestLine(sides: Dp, news: Boolean, latest: () -> Unit) = Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = sides)) {
    val shape = corner(22.dp)
    PlainButton(latestWords(news), Modifier.padding(vertical = 8.dp).fillMaxWidth().background(Zh.colors.raised, shape).clip(shape), icon = Lucide.ArrowDown) { latest() }
}

@Composable
internal fun ColumnScope.DayLine(day: String) = Note(day, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp))

/** What is under it he has not read yet. */
@Composable
internal fun NewLine() = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Hairline(Modifier.weight(1f))
    Note("New")
    Hairline(Modifier.weight(1f))
}

@Composable
internal fun WorkingLine(words: String, stop: (() -> Unit)?) = Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Dot(Tone.ALIVE)
    Note(words, Modifier.weight(1f, fill = false))
    if (stop != null) PlainButton("Stop", onClick = stop)
}

/**
 * The box to write in. [offers] stand over it while there are some, and [dismiss] closes them for the
 * words that are there. [wordless]: files alone can be sent.
 */
@Composable
internal fun TalkBox(
    here: Here,
    label: String,
    draft: TextFieldState,
    files: Files,
    focus: FocusRequester,
    enabled: Boolean,
    offers: List<Offer>,
    dismiss: () -> Unit,
    sides: Dp,
    canSend: Boolean = true,
    wordless: Boolean = true,
    picking: String? = null,
    /** Opens the dialog for a task. Then the paper clip is a plus that offers both. */
    task: (() -> Unit)? = null,
    above: @Composable ColumnScope.() -> Unit = {},
    send: (String) -> Unit,
) {
    val text = draft.text.toString()
    // The one that Enter takes. A new letter starts at the best one again.
    var at by remember(text) { mutableStateOf(0) }
    val length = text.count { !it.isLowSurrogate() }
    val ready = enabled && canSend && !files.busy && !files.failed && length <= LONGEST && (text.isNotBlank() || wordless && !files.empty)
    val desk = Zh.desk
    val shape = corner(if (desk) 24.dp else 27.dp)
    // It comes with the first letter, so that an empty box is calm.
    val sends = text.isNotEmpty() || !files.empty
    val colors = Zh.colors
    Column(Modifier.fillMaxWidth().background(colors.page).navigationBarsPadding().imePadding().padding(start = sides, end = sides, top = if (Zh.desk) 6.dp else 12.dp, bottom = if (Zh.desk) 20.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PickedFiles(files)
        above()
        if (offers.isNotEmpty()) {
            if (picking != null) Note("Choose $picking")
            Offers(offers, at) { it.take() }
        }
        if (length > LONGEST) Trouble("Messages can be at most 64,000 characters.")
        Row(
            Modifier.fillMaxWidth().background(if (desk) colors.page else colors.raised, shape).border(1.dp, colors.fieldLine, shape).padding(horizontal = if (desk) 7.dp else 5.dp, vertical = if (desk) 6.dp else 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AddFilesButton(files, enabled, task)
            BasicTextField(
                state = draft,
                modifier = Modifier.weight(1f).align(Alignment.CenterVertically).focusRequester(focus).pasteFiles(enabled, files::select)
                    .offerKeys(offers.size, at, { at = it }, { offers[at.coerceIn(offers.indices)].take() }) { dismiss() }
                    // While a letter is still put together, Enter belongs to that.
                    .sendOnEnter { if (ready && draft.composition == null) send(draft.text.toString()) }.tabLeaves().semantics { contentDescription = label },
                enabled = enabled,
                textStyle = Zh.type.field.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = if (Zh.desk) 12 else 6),
                decorator = { inner ->
                    Box(Modifier.heightIn(min = Finger).padding(horizontal = 5.dp, vertical = if (Zh.desk) 6.dp else 9.dp), Alignment.CenterStart) {
                        if (draft.text.isEmpty()) Text(label, Modifier.semantics { hideFromAccessibility() }, Zh.type.field, colors.textMuted, maxLines = 1)
                        inner()
                    }
                },
            )
            DictateButton(here, enabled) {
                val (updated, caret) = insertDictation(draft.text.toString(), draft.selection.start, draft.selection.end, it)
                draft.edit { replace(0, this.length, updated); selection = TextRange(caret) }
                val _ = runCatching { focus.requestFocus() }
            }
            if (sends) IconButton(Lucide.ArrowUp, "Send", Modifier.background(colors.action, corner(if (desk) 17.dp else 22.dp)),
                enabled = ready, color = colors.actionText) { send(draft.text.toString()) }
        }
    }
}
