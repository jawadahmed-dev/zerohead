package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.zerohead.mobile.character.LocalCast
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.telemetry
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.model.TelemetryStatus
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.approvals.ApprovalsScreen
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.KeepSending
import app.zerohead.mobile.screens.connectors.ConnectorsScreen
import app.zerohead.mobile.screens.data.HoldBanner
import app.zerohead.mobile.screens.home.HomeScreen
import app.zerohead.mobile.screens.inbox.InboxScreen
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.library.LibraryScreen
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.settings.UpdateLine
import app.zerohead.mobile.screens.tasks.RunsScreen
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.TasksScreen
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.work.RoutinesScreen
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.LocalTelemetry
import app.zerohead.mobile.shell.Notices
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.Sections
import app.zerohead.mobile.shell.TelemetryNotice
import app.zerohead.mobile.shell.allScreens
import app.zerohead.mobile.shell.rememberNotice
import app.zerohead.mobile.shell.rememberOverview
import app.zerohead.mobile.shell.screen
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.Serializable

/** Nothing is open beside a list. */
@Serializable internal data object NothingRoute

/**
 * The sections whose list stays beside what is opened from it, with the list. **A new section with a
 * list goes in here**, and its screens need nothing else: on a wide window they get the pane on the
 * right, and on a narrow one the whole place, as on a phone.
 */
private fun listOf(section: Section): (@Composable (Here) -> Unit)? = when (section) {
    Section.TODAY -> { here -> HomeScreen(here) }
    Section.TASKS -> { here -> TasksScreen(here) }
    Section.INBOX -> { here -> InboxScreen(here) }
    Section.RUNS -> { here -> RunsScreen(here) }
    Section.APPROVALS -> { here -> ApprovalsScreen(here) }
    Section.ROUTINES -> { here -> RoutinesScreen(here) }
    Section.LIBRARY -> { here -> LibraryScreen(here) }
    Section.CONNECTORS -> { here -> ConnectorsScreen(here) }
    else -> null
}

/** The pane on the right of a list, for what is in it. Null outside of one. */
internal class Pane(
    /** The list is hidden, so this has all the room. */
    val whole: Boolean,
    /** Gives it all the room, or the list back. Null where there is room for one of them only. */
    val turn: (() -> Unit)?,
    /** Nothing is under what it shows, so the way back closes the pane. */
    val first: Boolean,
    /** Back to the list alone. */
    val close: () -> Unit,
)

internal val LocalPane = staticCompositionLocalOf<Pane?> { null }

/** One company in a window: the sidebar, and beside it the section that is open. */
@Composable
internal fun DesktopCompany(
    phone: Phone,
    company: Company,
    companies: List<Company>,
    sections: Sections,
    connection: ConnectionState,
    levels: Levels,
    telemetry: Live<TelemetryStatus>,
    onCompany: (String) -> Unit,
) {
    val computer = phone.computer
    val api = remember(computer, company.id) { computer.company(company.id) }
    LaunchedEffect(api) { computer.rpc.follow(if (company.id.isEmpty()) emptySet() else setOf(company.id)) }
    val all = rememberOverview(api)
    val kept = rememberSaveableStateHolder()
    // The sidebar stays while the sections change, so it is told which one it works with.
    var here by remember(company, companies, all, levels) { mutableStateOf<Here?>(null) }
    var keysShown by remember { mutableStateOf(false) }
    val over = remember { Over() }

    val backdrop = remember { Backdrop() }

    CompositionLocalProvider(LocalCast provides all.cast, LocalTelemetry provides telemetry, LocalBackdrop provides backdrop) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val room = maxWidth
            val side = rememberWidth(SIDEBAR)
            Landscape(backdrop)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(side.now(room)).fillMaxHeight().padding(start = AIR, top = AIR, bottom = AIR).floats(shade = false).semantics { isTraversalGroup = true }) { here?.let { Sidebar(it) } }
                Edge(SIDEBAR, side, room)
                Column(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }) {
                    Notices(rememberNotice(connection), computer.rpc::retryNow)
                    TelemetryNotice(computer, levels, telemetry, sections)
                    HoldBanner(computer, levels, sections, inCompany = company.id.isNotEmpty())
                    UpdateLine(computer, levels)
                    val section = sections.now
                    kept.SaveableStateProvider(section.name) {
                        val nav = rememberNavController()
                        val now = remember(company, companies, all, levels, nav) { Here(phone, company, companies, api, levels, all, sections, nav, over, choose = onCompany) }
                        val desk = LocalDesk.current
                        SideEffect {
                            here = now
                            desk?.here = now
                        }
                        Box(Modifier.weight(1f)) {
                            val list = listOf(section)
                            if (list == null || company.id.isEmpty()) NavHost(nav, section.root, Modifier.fillMaxSize()) { allScreens(now) }
                            else ListAndDetail(now, nav, if (section == Section.TODAY) TODAY_PANE else LIST_PANE, list)
                        }
                        LaunchedEffect(sections.waiting) {
                            sections.waiting?.let {
                                if (sections.fresh) nav.popBackStack(section.first, inclusive = false)
                                sections.fresh = false
                                sections.waiting = null
                                if (over.takes(it)) over.route = it else nav.navigate(it)
                            }
                        }
                    }
                }
            }
            // Over the page, which would cut it off. The sidebar itself stays first, for a screen reader too.
            FloatShade(Modifier.width(side.now(room)).fillMaxHeight().padding(start = AIR, top = AIR, bottom = AIR))
        }
        val open = here
        if (open != null) KeepSending(open)
        if (open != null && company.id.isNotEmpty()) {
            OnKey(Shortcut.SEARCH) { true.also { open.go(SearchRoute) } }
            OnKey(Shortcut.CAPTURE) { true.also { open.go(CaptureRoute) } }
        }
        val route = over.route
        if (open != null && route != null) OverScreen(route, remember(open) { open.inside() })
        OnKey(Shortcut.SETTINGS) { true.also { sections.open(Section.SETTINGS) } }
        OnKey(Shortcut.KEYS) { true.also { keysShown = true } }
        val keys = LocalDesk.current?.keys
        if (keysShown && keys != null) KeysSheet(keys) { keysShown = false }
    }
}

/** What is at the bottom of a section's own way back. */
internal val Section.first: Any get() = if (listOf(this) == null) root else NothingRoute

@Composable
private fun paneSurface(floats: Boolean): Modifier {
    val floating = Modifier.padding(start = 6.dp, top = AIR, end = AIR, bottom = AIR).floats().clip(FloatShape)
    return if (floats) floating else Modifier.background(Zh.colors.page)
}

/** A list, and beside it what was opened from it. */
@Composable
private fun ListAndDetail(here: Here, nav: NavHostController, part: Sized, list: @Composable (Here) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val at by nav.currentBackStackEntryAsState()
    val open = at?.destination?.hasRoute<NothingRoute>() == false
    val room = maxWidth
    val both = room >= part.least + part.rest
    var whole by rememberSaveable { mutableStateOf(false) }
    val width = rememberWidth(part)
    val first = remember(at) { nav.previousBackStackEntry?.destination?.hasRoute<NothingRoute>() != false }
    val pane = Pane(whole || !both, if (both) ({ whole = !whole }) else null, first) { nav.popBackStack(NothingRoute, inclusive = false) }
    val beside = remember(here) { here.beside(NothingRoute) }
    // In a narrow window it goes away while something is open, and comes back as it was.
    val kept = rememberSaveableStateHolder()
    Row(Modifier.fillMaxSize()) {
        if (!open || (both && !whole)) Box(if (open) Modifier.width(width.now(room)).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight()) { kept.SaveableStateProvider("list") { list(beside) } }
        val floats = open && both && !whole
        if (floats) Edge(part, width, room)
        // Asked for in the same way in both cases, or what is open in it forgets what it was doing when it changes.
        val surface = paneSurface(floats)
        // Always there, because it is what a press in the list opens something in.
        Box(
            if (!open) Modifier.width(0.dp)
            else Modifier.weight(1f).fillMaxHeight().then(surface),
        ) {
            Turned(floats) {
                CompositionLocalProvider(LocalPane provides pane) {
                    NavHost(nav, NothingRoute, Modifier.fillMaxSize()) {
                        screen<NothingRoute> {}
                        allScreens(here)
                    }
                }
            }
        }
    }
}

/** The chat, or the agent's page, that Team shows now: a conversation's ID or an agent's. */
@Composable
internal fun Here.nowShowing(): String? {
    val at by nav.currentBackStackEntryAsState()
    val entry = at?.takeIf { sections.now == Section.TEAM || sections.now == Section.TODAY } ?: return null
    return remember(entry) {
        when {
            entry.destination.hasRoute<ChatRoute>() -> entry.toRoute<ChatRoute>().task
            entry.destination.hasRoute<TaskRoute>() -> entry.toRoute<TaskRoute>().id
            entry.destination.hasRoute<ItemRoute>() -> entry.toRoute<ItemRoute>().id
            entry.destination.hasRoute<AgentRoute>() -> entry.toRoute<AgentRoute>().id
            else -> null
        }
    }
}
