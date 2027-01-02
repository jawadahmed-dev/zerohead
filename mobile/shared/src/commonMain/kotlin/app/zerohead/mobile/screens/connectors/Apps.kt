package app.zerohead.mobile.screens.connectors

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.icons.APP_MARKS
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.ComposioToolkit
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.theme.Zh

/** How the apps to connect are shown. The owner chooses one (`plan/73`), and [appsLook] is that choice. */
internal enum class AppsLook {
    /** The popular ones, and the others folded by what they are for. */
    GROUPS,

    /** Tiles, with the groups to pick from above them. */
    TILES,

    /** Only what is connected, and one button that opens the whole list. */
    BUTTON,
}

/** Only the tests, which draw all of them, set it. */
internal var appsLook = AppsLook.GROUPS

internal const val THROUGH = "You sign in through Composio, another company. What bots read and send there passes through it."

// A computer with an older zerohead does not name the approved apps, so these stand in for them.
private val fewApps = listOf(
    ComposioToolkit("gmail", "Gmail", "Read, sort and send email", featured = true),
    ComposioToolkit("googlecalendar", "Google Calendar", "See and plan meetings", featured = true),
    ComposioToolkit("slack", "Slack", "Read channels and send messages", featured = true),
    ComposioToolkit("googledrive", "Google Drive", "Find, read and add files", featured = true),
    ComposioToolkit("notion", "Notion", "Read and write pages and notes", featured = true),
    ComposioToolkit("linear", "Linear", "Issues and projects", featured = true),
    ComposioToolkit("hubspot", "HubSpot", "Contacts, companies and deals", featured = true),
    ComposioToolkit("github", "GitHub", "Code, issues and pull requests", featured = true),
)

/** The apps this computer may connect. */
internal fun approvedApps(said: List<ComposioToolkit>?): List<ComposioToolkit> = said?.filter { it.category != null }?.ifEmpty { null } ?: fewApps

internal fun ComposioToolkit.matches(words: String) =
    words.isBlank() || listOf(name, description, category.orEmpty()).any { it.contains(words.trim(), ignoreCase = true) }

private val drawn = HashMap<String, ImageVector?>()

private fun markOf(app: String): ImageVector? = drawn.getOrPut(app) {
    APP_MARKS[app]?.let { path ->
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(addPathNodes(path), fill = SolidColor(androidx.compose.ui.graphics.Color.Black)).build()
    }
}

/** An app's mark in the colour of the words, so a page of them stays calm. Without one, its first letter. */
@Composable
internal fun AppMark(app: String?, name: String, size: Dp = 34.dp, bare: Boolean = false) =
    Box(Modifier.size(size).then(if (bare) Modifier else Modifier.background(Zh.colors.raised, if (app == null) CircleShape else corner(8.dp))), contentAlignment = Alignment.Center) {
        val mark = app?.let { markOf(it.removeSuffix("_mcp")) }
        if (mark != null) Icon(mark, size = if (bare) size * 0.86f else size * 0.53f)
        else Text(name.firstOrNull()?.uppercase().orEmpty(), style = Zh.type.small)
    }

@Composable
internal fun AppLine(title: String, note: String, app: String?, on: Boolean = false, open: () -> Unit) {
    val mark = @Composable { AppMark(app, title) }
    if (Zh.desk) DeskRow(AnnotatedString(title), open, Modifier.wider(10.dp), note = note, noteLines = Int.MAX_VALUE, on = on, alone = false, line = false, leading = mark)
    else ListRow(title, note, open, noteLines = Int.MAX_VALUE, leading = mark, trailing = { Chevron() })
}

@Composable
private fun AppTile(app: ComposioToolkit, modifier: Modifier, open: () -> Unit) = Column(
    modifier.background(Zh.colors.raised, CardShape).press(shape = CardShape, onClick = open).heightIn(min = 96.dp).padding(12.dp),
    Arrangement.spacedBy(3.dp),
) {
    val mark = markOf(app.slug)
    Box(Modifier.size(26.dp).padding(bottom = 4.dp), contentAlignment = Alignment.CenterStart) {
        if (mark != null) Icon(mark, size = 20.dp) else Text(app.name.take(1).uppercase(), style = Zh.type.strong)
    }
    Text(app.name, style = Zh.type.strong)
    Text(app.description, style = Zh.type.small, color = Zh.colors.textMuted)
}

private fun LazyListScope.tiles(apps: List<ComposioToolkit>, across: Int, open: (ComposioToolkit) -> Unit) =
    items(apps.chunked(across), key = { "tiles/${it.first().slug}" }) { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            row.forEach { app -> AppTile(app, Modifier.weight(1f).fillMaxHeight()) { open(app) } }
            repeat(across - row.size) { Box(Modifier.weight(1f)) }
        }
    }

private fun LazyListScope.lines(apps: List<ComposioToolkit>, open: (ComposioToolkit) -> Unit) =
    items(apps, key = { "app/${it.slug}" }) { app -> AppLine(app.name, app.description, app.slug) { open(app) } }

/** What the lists remember while the page is open. */
internal class AppsShown {
    var unfolded by mutableStateOf(emptySet<String>())
    var group by mutableStateOf<String?>(null)
    var all by mutableStateOf(false)
}

@Composable
internal fun rememberAppsShown() = remember { AppsShown() }

private fun LazyListScope.groups(apps: List<ComposioToolkit>, shown: AppsShown, open: (ComposioToolkit) -> Unit) {
    val popular = apps.filter { it.featured }
    if (popular.isNotEmpty()) {
        item("popular") { Label("Popular apps") }
        lines(popular, open)
    }
    val others = apps.filterNot { it.featured }.groupBy { it.category ?: "More apps" }
    if (others.isNotEmpty()) item("more") { Label("More apps") }
    others.forEach { (group, inside) ->
        val unfolded = group in shown.unfolded
        item("group/$group") {
            FoldLine("$group, ${inside.size}", unfolded) { shown.unfolded = if (unfolded) shown.unfolded - group else shown.unfolded + group }
        }
        if (unfolded) lines(inside, open)
    }
}

/** The apps to connect, without those that are connected. Words to look for stand above all looks. */
internal fun LazyListScope.appsToConnect(apps: List<ComposioToolkit>, words: String, shown: AppsShown, across: Int, open: (ComposioToolkit) -> Unit) {
    val found = apps.filter { it.matches(words) }
    if (words.isNotBlank()) {
        if (found.isNotEmpty()) item("found") { Label("Apps to connect") }
        if (appsLook == AppsLook.TILES) tiles(found, across, open) else lines(found, open)
        return
    }
    when (appsLook) {
        AppsLook.GROUPS -> groups(apps, shown, open)
        AppsLook.TILES -> {
            item("groups") {
                Label("Connect an app")
                val names = apps.mapNotNull { it.category }.distinct()
                Filters(listOf(Filter<String?>(null, "Popular")) + names.map { Filter<String?>(it, it) }, shown.group, { shown.group = it }, Modifier.padding(bottom = 10.dp))
            }
            tiles(apps.filter { app -> shown.group?.let { it == app.category } ?: app.featured }, across, open)
        }
        AppsLook.BUTTON -> item("add") {
            OutlineButton("Connect an app", Modifier.padding(top = 18.dp), icon = Lucide.Plus) { shown.all = true }
        }
    }
}

/** The whole list over the page, for [AppsLook.BUTTON]. */
@Composable
internal fun AllApps(apps: List<ComposioToolkit>, close: () -> Unit, open: (ComposioToolkit) -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    Sheet("Connect an app", close, large = true, out = { PlainButton("Close", onClick = close) }) {
        if (Zh.desk) SearchBox(words, { words = it }, "Search apps") else Input(words, { words = it }, "Search apps", placeholder = "Search apps")
        val found = apps.filter { it.matches(words) }
        if (found.isEmpty()) Note(noApp(words))
        found.groupBy { if (it.featured) "Popular apps" else it.category ?: "More apps" }.forEach { (group, inside) ->
            Label(group)
            inside.forEach { app -> AppLine(app.name, app.description, app.slug) { open(app) } }
        }
    }
}

internal fun noApp(words: String) = "zerohead cannot connect “${words.trim()}” yet."
