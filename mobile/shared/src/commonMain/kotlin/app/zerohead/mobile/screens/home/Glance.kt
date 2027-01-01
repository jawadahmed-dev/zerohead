package app.zerohead.mobile.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.LibraryItem
import app.zerohead.mobile.lib.finishedByDay
import app.zerohead.mobile.lib.madeLately
import app.zerohead.mobile.lib.sameDay
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.screens.library.FileTile
import app.zerohead.mobile.screens.library.madeWords
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.work.DeskViewer
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh

/** What the team made last, large enough to see what it is. Without anything from today it is what came before. */
@Composable
internal fun MadeLately(here: Here, media: List<MediaItem>, columns: Int, refresh: () -> Unit) {
    val now = here.all.now
    val made = remember(media, here.all.pages.value, columns, now / 60_000) { madeLately(media, here.all.pages.value.orEmpty(), now, columns * 2) }
    if (made.isEmpty()) return
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (made.all { sameDay(it.at, now) }) "Made today" else "Made lately", Modifier.weight(1f).semantics { heading() }, Zh.type.label)
        TextLink("Library") { here.sections.open(Section.LIBRARY) }
    }
    for (row in made.chunked(columns)) Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), Arrangement.spacedBy(20.dp)) {
        for (item in row) Box(Modifier.weight(1f)) {
            when (item) {
                is LibraryItem.File -> FileTile(here, item.media) { open = item.media.attachment.id }
                is LibraryItem.Page -> PageTile(here, item)
            }
        }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
    open?.let { id ->
        DeskViewer(here, made.filterIsInstance<LibraryItem.File>().map { it.media }.filter { it.attachment.kind != "link" }, id, { open = it }, refresh) { open = null }
    }
}

@Composable
private fun PageTile(here: Here, item: LibraryItem.Page) = Column(
    Modifier.fillMaxWidth().press(shape = CardShape, label = "Open") { here.go(MemoryPageRoute(item.page.path)) }.padding(bottom = 4.dp), Arrangement.spacedBy(1.dp),
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 5.dp).aspectRatio(1.1f).clip(CardShape).background(Zh.colors.raised).padding(16.dp), Arrangement.SpaceBetween) {
        Text(item.page.title, style = Zh.type.slip.copy(fontSize = 17.sp, lineHeight = 21.sp), maxLines = 4)
        Icon(Lucide.BookOpen, size = 18.dp, color = Zh.colors.textMuted)
    }
    Text("A page in company memory", style = Zh.type.button.copy(lineHeight = 18.sp), maxLines = 1)
    Text(madeWords(here, item.maker, item.at), style = Zh.type.small.copy(lineHeight = 17.sp), color = Zh.colors.textMuted, maxLines = 2)
}

/** How much was finished on each of the last seven days. */
@Composable
internal fun SevenDays(here: Here, modifier: Modifier = Modifier) {
    val now = here.all.now
    val tasks = here.all.tasks.value.orEmpty()
    val days = remember(tasks, now / 60_000) { finishedByDay(tasks, now) }
    val sum = days.sumOf { it.count }
    if (sum == 0) return
    val most = days.maxOf { it.count }
    Column(modifier.fillMaxWidth().widthIn(max = 620.dp)) {
        Text("The last seven days", Modifier.padding(bottom = 12.dp).semantics { heading() }, Zh.type.label)
        Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
            for (day in days) Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${day.long}: ${day.count} finished" }, Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                if (day.count > 0) Text("${day.count}", style = Zh.type.small.copy(fontWeight = FontWeight(650)))
                Box(Modifier.fillMaxWidth().height((96f * day.count / most).coerceAtLeast(3f).dp).background(if (day == days.last()) Zh.colors.text else Zh.colors.fieldLine, corner(5.dp)))
                Text(day.short, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 1)
            }
        }
        val today = days.last().count
        val tasksDone = "$sum ${if (sum == 1) "task" else "tasks"} finished"
        Note(if (today == sum) "$tasksDone, all of it today" else "$tasksDone, ${if (today == 0) "none" else "$today"} of them today", Modifier.padding(top = 10.dp))
    }
}
