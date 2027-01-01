package app.zerohead.mobile.screens.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.forGallery
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.LibraryItem
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.chatDay
import app.zerohead.mobile.lib.documentLabel
import app.zerohead.mobile.lib.proposalTitle
import app.zerohead.mobile.lib.weekdayOf
import app.zerohead.mobile.model.LibraryAttachment
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Chevron
import app.zerohead.mobile.parts.NeedShape
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.platform.thumbnail
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.memory.MemoryProposalsRoute
import app.zerohead.mobile.screens.memory.authorName
import app.zerohead.mobile.screens.work.address
import app.zerohead.mobile.screens.work.hostOf
import app.zerohead.mobile.screens.work.iconOf
import app.zerohead.mobile.screens.work.source
import app.zerohead.mobile.screens.work.uploader
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.attachmentBytes
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

/** What the Library gives each of its parts: its name with the kinds, first in the part's own list, and on a phone whether the owner looks for something. */
internal class InLibrary(
    val finding: Boolean,
    /** In a window: the name has the part's own search and what can be done in it on its line, and [end] stands at the end of the kinds. */
    val top: @Composable (search: @Composable () -> Unit, acts: (@Composable () -> Unit)?, end: (@Composable () -> Unit)?) -> Unit = { _, _, _ -> },
    val head: @Composable () -> Unit = {},
)

/** "Ada, yesterday", "Ada, Monday" within a week, then "Ada, 12 December". */
@Composable
internal fun madeWords(here: Here, maker: String?, at: Long): String {
    val name = if (maker == "owner") "You" else maker?.let(here.all::nameOf)
    val now = here.all.now
    val day = at.takeIf { it > 0 }?.let { chatDay(it, now) }?.let { if (it == "Today" || it == "Yesterday") it.lowercase() else if (now - at < 6 * 86_400_000L) weekdayOf(at) else it }
    return listOfNotNull(name, day).joinToString(", ")
}

/** The name of a part of the Library, quieter than what stands under it. */
@Composable
internal fun Part(text: String) = Text(text, Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() }, color = Zh.colors.textSecondary)

/** One page the team wrote. */
@Composable
internal fun PageRow(title: String, by: String, snippet: String? = null, waits: Boolean = false, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(shape = CardShape, onClick = open).heightIn(min = 58.dp).padding(start = 4.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Icon(Lucide.FileText, size = 20.dp, color = Zh.colors.textSecondary)
    Column(Modifier.weight(1f)) {
        Text(title, style = Zh.type.body.copy(lineHeight = 20.sp, fontWeight = FontWeight(600)))
        if (!snippet.isNullOrBlank()) Text(snippet, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 2)
        if (by.isNotEmpty()) Text(by, style = Zh.type.small, color = if (waits) Zh.colors.light else Zh.colors.textMuted)
    }
    Chevron()
}

/** Under this the words about a page stand under its name, and not at the end of its line. */
internal val PAGE_LINE = 400.dp

/** The same in a window, for a list that is [width] wide. */
@Composable
internal fun DeskPageRow(here: Here, page: MemoryPageInfo, on: Boolean, alone: Boolean, width: Dp, agent: String? = null, snippet: String? = null, waits: Boolean = false) {
    val item = LibraryItem.Page(page)
    val by = madeWords(here, item.maker, item.at)
    val beside = width >= PAGE_LINE
    val under = if (waits) "A change waits for your review" else snippet?.ifBlank { null }
    DeskRow(
        AnnotatedString(page.title), { here.go(MemoryPageRoute(page.path, agent)) }, Modifier.wider(10.dp),
        note = if (beside) under else listOfNotNull(under, by.ifEmpty { null }).joinToString("\n"), noteLines = 3, noteColor = if (waits) Zh.colors.light else Zh.colors.textSecondary,
        on = on, alone = alone, line = false, leading = { Icon(Lucide.BookOpen, size = 18.dp, color = Zh.colors.textSecondary) },
        columns = if (beside && by.isNotEmpty()) ({ Text(by, Modifier.widthIn(max = 200.dp), Zh.type.small, Zh.colors.textMuted, maxLines = 1) }) else null,
    )
}

/** What an agent wrote and nobody reads before the owner has: the first one, and how many more. */
@Composable
internal fun ReviewCard(here: Here, agent: String?, waiting: List<MemoryProposal>, known: (String) -> Boolean) {
    val first = waiting.firstOrNull() ?: return
    val name = here.authorName(first.author)
    val read = { here.go(MemoryProposalsRoute(agent)) }
    if (Zh.desk) return Row(
        Modifier.padding(top = 16.dp).wider(10.dp).fillMaxWidth().background(Zh.colors.raised, NeedShape).padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        AgentFace(first.author.id.takeIf { it.startsWith("agent:") }?.removePrefix("agent:"), name, size = 38.dp)
        Column(Modifier.weight(1f)) {
            val amber = Zh.colors.light
            val new = !known(first.path)
            Text(proposalTitle(first), style = Zh.type.cardTitle)
            Text(rich { append(if (new) "$name wrote it. " else "$name changed it. "); colored("It waits for your review.", amber) }, style = Zh.type.small, color = Zh.colors.textSecondary)
            if (waiting.size > 1) TextLink("${waiting.size - 1} more ${if (waiting.size == 2) "waits" else "wait"} for your review", onClick = read)
        }
        OutlineButton("Read it", onClick = read)
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).background(Zh.colors.raised, CardShape).padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            AgentFace(first.author.id.takeIf { it.startsWith("agent:") }?.removePrefix("agent:"), name, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(proposalTitle(first), style = Zh.type.cardTitle)
                Text("Waits for your review", style = Zh.type.small, color = Zh.colors.light)
                Note(if (known(first.path)) "$name changed it" else "$name wrote it")
            }
            if (!largeLetters) OutlineButton("Read it", onClick = read)
        }
        if (largeLetters) OutlineButton("Read it", Modifier.padding(top = 10.dp), onClick = read)
        if (waiting.size > 1) TextLink("${waiting.size - 1} more ${if (waiting.size == 2) "waits" else "wait"} for your review", onClick = read)
    }
}

/** How many files stand beside each other. */
internal val fileColumns: Int @Composable get() = if (largeLetters) 2 else 3

/** Files as small pictures, each with its name, who made it and when. */
internal fun LazyListScope.fileGrid(here: Here, all: List<MediaItem>, columns: Int, open: (MediaItem) -> Unit) =
    items(all.chunked(columns), { row -> "files/${row.first().attachment.id}" }) { row ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp)) {
            for (one in row) key(one.attachment.id) { Box(Modifier.weight(1f)) { FileTile(here, one) { open(one) } } }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }

@Composable
internal fun FileTile(here: Here, item: MediaItem, open: () -> Unit) {
    val file = item.attachment
    val picture = rememberPicture(here, file)
    val colors = Zh.colors
    Column(Modifier.fillMaxWidth().press(shape = CardShape, label = "Open", onClick = open).padding(bottom = 4.dp), Arrangement.spacedBy(1.dp)) {
        Box(Modifier.fillMaxWidth().padding(bottom = 5.dp).aspectRatio(1.1f).clip(CardShape).background(colors.current), Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Icon(iconOf(file.kind), size = 24.dp, color = colors.textSecondary)
                val kind = file.address()?.let(::hostOf) ?: if (file.kind == "document") documentLabel(file.mimeType) else null
                if (kind != null) Text(kind, style = Zh.type.small.copy(fontSize = 12.sp), color = colors.textSecondary, maxLines = 1)
            }
        }
        Text(file.title, style = Zh.type.button.copy(lineHeight = 18.sp), maxLines = 2)
        Text(madeWords(here, file.agentId ?: "owner", file.createdAt), style = Zh.type.small.copy(lineHeight = 17.sp), color = colors.textMuted, maxLines = 2)
    }
}

@Composable
private fun rememberPicture(here: Here, file: LibraryAttachment): ImageBitmap? {
    val api = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    var picture by remember(file.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(api, file.id) {
        if (file.kind == "image") try {
            picture = thumbnail(api.attachment(file.forGallery()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Its name stays, and opening it tries again.
        }
    }
    return picture
}

/** One file with what can be done with it. */
@Composable
internal fun FileSheet(here: Here, item: MediaItem, close: () -> Unit, delete: () -> Unit) {
    val file = item.attachment
    val browser = LocalUriHandler.current
    val source = item.source(here)
    val kind = when (file.kind) { "image" -> "Picture"; "video" -> "Video"; "audio" -> "Sound"; "link" -> "Link"; else -> "Document" }
    Sheet(
        kind, close,
        out = { PlainButton("Close", onClick = close) },
        more = { PlainButton("Delete attachment", onClick = delete) },
    ) {
        if (file.kind == "link") {
            Text(file.title, style = Zh.type.strong)
            file.caption?.let { Text(it) }
            file.address()?.let { url -> OutlineButton(hostOf(url), icon = Lucide.ExternalLink) { browser.openUri(url) } }
        } else Gallery(here, listOf(file.forGallery()))
        Column(Modifier.padding(top = 10.dp)) {
            val go = source.go
            if (go != null) TextLink(source.words) { close(); go() } else Note(source.words)
            Note(listOfNotNull(item.uploader(), agoWords(file.createdAt, here.all.now), file.bytes?.takeUnless { file.kind == "document" || it == 0L }?.let(::attachmentBytes)).joinToString(" · "))
        }
    }
}
