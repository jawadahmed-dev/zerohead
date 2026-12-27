package app.zerohead.mobile.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.AgentsState
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.LocalMainButtons
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Segmented
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.start.NewCompanyRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.theme.Pine
import app.zerohead.mobile.theme.SidePaper
import app.zerohead.mobile.theme.ViewChoice
import app.zerohead.mobile.theme.Zh

/** How many tops are on the screen, which in Alpine are dark in the light theme too. */
internal val LocalTops = staticCompositionLocalOf<MutableIntState?> { null }

/** Words in the bars stay in their row. Everything under them grows as far as the owner set it. */
@Composable
internal fun BarScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)), content = content)
}

/** The top of a view, up to the edge of the phone: the theme's side, or pine in Alpine (`.side`). */
@Composable
fun TopSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val tops = LocalTops.current
    if (tops != null) DisposableEffect(tops) {
        tops.intValue++
        onDispose { tops.intValue-- }
    }
    SidePaper {
        Column(
            modifier.fillMaxWidth().background(Zh.colors.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
            content = content,
        )
    }
}

/** The mark: two peaks holding a dot. The dot is water while any agent runs. */
@Composable
fun Mark(running: Boolean, modifier: Modifier = Modifier) {
    val colors = Zh.colors
    val alpine = Zh.look.alpine
    val dot by animateColorAsState(if (running) colors.water else if (alpine) Pine.sun else colors.textMuted)
    val ink = colors.text
    Canvas(modifier.size(if (alpine) 24.dp else 19.dp)) {
        scale(size.width / 24, Offset.Zero) {
            val peaks = Path().apply {
                moveTo(2f, 19f)
                lineTo(8.5f, 7.5f)
                lineTo(12f, 13.5f)
                lineTo(15.5f, 6f)
                lineTo(22f, 19f)
            }
            drawPath(peaks, ink, style = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(dot, 1.7f, Offset(12f, 7.2f))
        }
    }
}

/** Chats or Workspace. [unread] is said in Workspace, where the list of chats is not on the screen. */
@Composable
fun ViewSwitch(here: Here, modifier: Modifier = Modifier) {
    val view = if (here.sections.now == Section.CHATS) ViewChoice.CHATS else ViewChoice.WORKSPACE
    val unread = if (view == ViewChoice.WORKSPACE) here.all.unreadChats else 0
    val shown = if (unread > 99) "99+" else "$unread"
    Segmented(
        listOf(
            Option(ViewChoice.CHATS, "Chats", if (unread > 0) "Chats, $shown with something new" else null),
            Option(ViewChoice.WORKSPACE, "Workspace"),
        ),
        view,
        {
            here.phone.appearance.chooseView(it)
            here.sections.open(if (it == ViewChoice.CHATS) Section.CHATS else here.sections.lastWork)
        },
        modifier.semantics { contentDescription = "View" },
        filled = view == ViewChoice.CHATS,
    ) {
        if (it == ViewChoice.CHATS && unread > 0) {
            Text(shown, Modifier.padding(start = 6.dp).semantics { hideFromAccessibility() }, Zh.type.button.copy(fontWeight = FontWeight(650)))
        }
    }
}

/** The first row of Workspace, and on Home everybody under it. */
@Composable
internal fun TopOfApp(here: Here, agents: Boolean) = TopSurface {
    val all = here.all
    val state = all.result?.state
    BarScale {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, end = 12.dp, top = 6.dp, bottom = if (agents && all.inOrder.isNotEmpty()) 0.dp else 6.dp),
            Arrangement.spacedBy(0.dp),
            Alignment.CenterVertically,
        ) {
            Box(
                Modifier.press { here.sections.open(Section.HOME) }.size(Finger).semantics { contentDescription = "zerohead, Home" },
                Alignment.CenterStart,
            ) { Mark(all.result?.running?.isNotEmpty() == true, Modifier.padding(start = 14.dp)) }
            ViewSwitch(here, Modifier.padding(end = 6.dp))
            CompanyButton(here, Modifier.weight(1f))
        }
        if (agents) Everybody(here)
    }
    val amber = state == AgentsState.NEEDS || state == AgentsState.STOPPED
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (amber) Zh.colors.light else Zh.colors.line))
}

/** Only where the owner looks how everybody is doing. Team has them all too. */
@Composable
private fun Everybody(here: Here) {
    val all = here.all
    if (all.inOrder.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 6.dp).semantics { contentDescription = "Agents" }, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(all.inOrder, { it.id }) { agent ->
            val line = all.lines[agent.id]
            Row(
                Modifier.press { here.go(AgentRoute(agent.id)) }.semantics(mergeDescendants = true) { contentDescription = "${agent.name}: ${line?.text.orEmpty()}" }
                    .heightIn(min = Finger).padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                AgentFace(agent.id, agent.name, ring = line?.ring)
                Text(agent.name, Modifier.semantics { hideFromAccessibility() }, Zh.type.button.copy(fontSize = 13.5.sp))
            }
        }
    }
}

/** "AR" for "Acme Robotics", "A" for "Acme". */
internal fun companyInitials(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "?" }

@Composable
fun CompanyButton(here: Here, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val colors = Zh.colors
    Box(modifier, Alignment.CenterEnd) {
        Row(
            Modifier.press { open = true }.semantics(mergeDescendants = true) { contentDescription = "Switch company, now ${here.company.name}" }
                .heightIn(min = Finger).padding(horizontal = 6.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Box(Modifier.size(18.dp).background(colors.raised, RoundedCornerShape(4.dp)), Alignment.Center) {
                Text(companyInitials(here.company.name), Modifier.semantics { hideFromAccessibility() }, Zh.type.small.copy(fontSize = 9.5.sp, lineHeight = 11.sp, fontWeight = FontWeight(700)), colors.textSecondary)
            }
            Text(
                here.company.name, Modifier.weight(1f, fill = false).semantics { hideFromAccessibility() },
                Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 18.sp), colors.textSecondary, maxLines = 1,
            )
            Icon(Lucide.ChevronsUpDown, size = 14.dp, color = colors.textMuted)
        }
        if (open) {
            Menu("Companies", { open = false }, minWidth = 220.dp, fromTop = true) {
                CompanyItems(here, { renaming = true }) { open = false }
            }
        }
    }
    if (renaming) RenameCompany(here) { renaming = false }
}

/** The companies of the computer and what can be done with this one, for a [Menu]. */
@Composable
fun ColumnScope.CompanyItems(here: Here, onRename: () -> Unit, onClose: () -> Unit) {
    MenuLabel("Companies")
    for (company in here.companies) {
        val on = company.id == here.company.id
        MenuItem(company.name, { onClose(); if (!on) here.choose(company.id) }, current = on, check = true)
    }
    MenuLine()
    MenuItem("Rename company", { onClose(); onRename() }, Lucide.Pencil)
    MenuItem("New company", { onClose(); here.go(NewCompanyRoute) }, Lucide.Plus)
}

@Composable
fun RenameCompany(here: Here, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(here.company.name) }
    val work = rememberWork()
    Sheet(
        "Rename company", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton(if (work.busy) "Saving…" else "Save name", enabled = !work.busy && name.isNotBlank()) {
                work.run {
                    here.api.rename(name.trim())
                    onClose()
                }
            }
        },
    ) {
        Field("Company name", error = if (name.isBlank()) "Company name is required." else null) { Input(name, { name = it }, "Company name", enabled = !work.busy) }
    }
}

/** Where the owner is, with search, capture and a new task (`.workspace-bar`). */
@Composable
internal fun PlaceRow(here: Here, place: String, isMain: Boolean) = Column {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(5.dp),
        Alignment.CenterVertically,
    ) {
        Text(place, Modifier.weight(1f).semantics { heading() }, Zh.type.body.copy(fontSize = 14.sp, fontWeight = FontWeight(650)), maxLines = 1)
        IconButton(Lucide.Search, "Search workspace", color = Zh.colors.textSecondary) { here.go(SearchRoute) }
        IconButton(Lucide.NotebookPen, "Capture", color = Zh.colors.textSecondary) { here.go(CaptureRoute) }
        // The main one of the screen, unless that has a main button itself.
        CompositionLocalProvider(LocalMainButtons provides null) {
            val open = { here.go(NewTaskRoute()) }
            if (isMain) MainButton("New task", icon = Lucide.Plus, onClick = open) else OutlineButton("New task", icon = Lucide.Plus, onClick = open)
        }
    }
    Hairline()
}
