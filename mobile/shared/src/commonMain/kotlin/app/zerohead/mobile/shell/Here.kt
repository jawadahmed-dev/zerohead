package app.zerohead.mobile.shell

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.ComposeNavigatorDestinationBuilder
import androidx.navigation.get
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.desktop.NothingRoute
import app.zerohead.mobile.desktop.Over
import app.zerohead.mobile.desktop.hasPane
import app.zerohead.mobile.desktop.staysBeside
import app.zerohead.mobile.desktop.THIS_SYSTEM
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.ChatsRoute
import app.zerohead.mobile.screens.connectors.ConnectorsRoute
import app.zerohead.mobile.screens.approvals.ApprovalsRoute
import app.zerohead.mobile.screens.home.HomeRoute
import app.zerohead.mobile.screens.inbox.InboxRoute
import app.zerohead.mobile.screens.library.LibraryRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.tasks.RunsRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.TasksRoute
import app.zerohead.mobile.screens.work.ActivityRoute
import app.zerohead.mobile.screens.work.GraphRoute
import app.zerohead.mobile.screens.work.ProjectsRoute
import app.zerohead.mobile.screens.work.RoutinesRoute
import app.zerohead.mobile.screens.work.ViewsRoute
import app.zerohead.mobile.theme.Appearance

/** This phone with the computer it opened: what is the same in every company. */
@Stable
class Phone(val account: Account, val stage: Stage.Open, val appVersion: String, val appearance: Appearance, val platform: Platform) {
    val computer: Computer get() = stage.api

    /** The version whose "What's new" was put away. */
    var newsPutAway by mutableStateOf<String?>(null)
}

/**
 * The places of the app that keep their own way back: the four at the bottom, and everything under
 * More. Each starts with [root] and keeps what was opened over it.
 */
enum class Section(val label: String, val icon: ImageVector, val root: Any) {
    TODAY("Today", Lucide.Sun, HomeRoute),

    /** The team is a list of chats. Its settings are one press away from each. */
    TEAM("Team", Lucide.Users, ChatsRoute),
    TASKS("Tasks", Lucide.ListChecks, TasksRoute),

    /** The company's pages, its files and its skills. */
    LIBRARY("Library", Lucide.BookOpen, LibraryRoute),

    // More, in the order of the menu.
    INBOX("Inbox", Lucide.Inbox, InboxRoute),
    GRAPH("Graph", Lucide.Waypoints, GraphRoute),
    ROUTINES("Routines", Lucide.Repeat, RoutinesRoute),
    VIEWS("Views", Lucide.PanelsTopLeft, ViewsRoute),
    PROJECTS("Projects", Lucide.FolderGit2, ProjectsRoute()),
    RUNS("Runs", Lucide.Play, RunsRoute),
    SPENDING("Spending", Lucide.Wallet, SpendingRoute),
    CONNECTORS("Connectors", Lucide.Plug, ConnectorsRoute),
    ACTIVITY("Activity", Lucide.Activity, ActivityRoute),
    APPROVALS("Approvals", Lucide.ClipboardCheck, ApprovalsRoute),
    SETTINGS("Settings", Lucide.Settings, SettingsRoute()),
    ;

    val inBar: Boolean get() = ordinal <= LIBRARY.ordinal
}

/** Which section is on the screen, for the whole computer. */
@Stable
class Sections internal constructor(private val current: androidx.compose.runtime.MutableState<Section>) {
    val now: Section get() = current.value

    /** Opened over the section as soon as it is there. */
    internal var waiting by mutableStateOf<Any?>(null)

    /** [waiting] is opened over the first screen of its section, and over nothing that was there. */
    internal var fresh = false

    /** Who Talk in the bar leads to. The lead, until the owner picks somebody else. */
    internal var talk by mutableStateOf<String?>(null)

    fun open(section: Section, over: Any? = null) {
        fresh = false
        waiting = over
        current.value = section
    }

    /** As the bar of the desktop app opens a chat: the one before it is not under it. */
    internal fun start(section: Section, over: Any) {
        open(section, over)
        fresh = true
    }
}

/** What every screen of one company works with. */
@Stable
class Here(
    val phone: Phone,
    val company: Company,
    val companies: List<Company>,
    val api: CompanyApi,
    val levels: Levels,
    /** What several screens show: agents, tasks, runs, the Inbox, the agents' state. */
    val all: Overview,
    val sections: Sections,
    val nav: NavHostController,
    /** In a window: what stands over the open screen. Null on a phone. */
    internal val over: Over? = null,
    /** This is for what stands over it, whose way back is to close. */
    private val inside: Boolean = false,
    /** Set for a list that stays beside what it opens: the next one takes the place of the last. */
    private val under: Any? = null,
    /** In a wide chat the task has a place beside the messages. */
    private val openTask: ((String) -> Unit)? = null,
    /** Shows another company. Nothing of this one stays. */
    val choose: (String) -> Unit,
) {
    val computer: Computer get() = phone.computer

    /** Its files are on the disk that this app sees, by the same names. Never on a phone. */
    internal val onThisDisk: Boolean get() = over != null && phone.stage.computer.id == THIS_SYSTEM

    /** Named for the company, so a switch never shows what belongs to another one. */
    fun key(name: String) = "${company.id}/$name"

    /** Opens [route] over this screen. A second press while it opens does nothing. */
    fun go(route: Any) {
        if (over != null && over.takes(route)) {
            over.route = route
            return
        }
        if (inside) over?.route = null
        if (!settled) return
        over?.way = 1
        if (route is TaskRoute && openTask != null) return openTask(route.id)
        if (under != null) {
            nav.popBackStack(under, inclusive = false)
            if (staysBeside(route)) return
            over?.talk = null
        } else if (staysBeside(route, if (inside) null else over?.talk)) return
        nav.navigate(route)
    }

    internal fun inside() = Here(phone, company, companies, api, levels, all, sections, nav, over, inside = true, choose = choose)

    internal fun beside(under: Any) = Here(phone, company, companies, api, levels, all, sections, nav, over, under = under, choose = choose)

    internal fun withTask(open: (String) -> Unit) = Here(phone, company, companies, api, levels, all, sections, nav, over, openTask = open, choose = choose)

    /** Opens [route] in place of this screen, such as a new task after it was written. */
    fun replace(route: Any) {
        if (inside) return go(route)
        if (!settled) return
        nav.popBackStack()
        nav.navigate(route)
    }

    fun back() {
        if (inside) over?.route = null
        else if (settled) {
            over?.way = -1
            // The first one of a window's pane is empty, and the chat over it is no entry of this way back.
            if (over != null && nav.currentDestination?.hasRoute<NothingRoute>() == true) over.talk = over.talk?.under
            else nav.popBackStack()
        }
    }

    /** The way back for the top of a screen, or null for the first one of its section. */
    val onBack: (() -> Unit)?
        @Composable get() {
            // Asked of the screen itself: during a swipe back the one under it is drawn too, and is not the current one yet.
            val entry = LocalLifecycleOwner.current as? NavBackStackEntry ?: return null
            val first = remember(entry) { runCatching { nav.getBackStackEntry(sections.now.root).id }.getOrNull() == entry.id }
            return if (first) null else ::back
        }

    private val settled: Boolean get() = nav.currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false

    /** A conversation, in Team, where its way back is the list of everybody. */
    fun openChat(task: String, bot: String, create: Boolean = false) {
        val route = ChatRoute(task, bot, create = create)
        // In a window it opens at the right of what is open.
        if (sections.now == Section.TEAM || over != null && hasPane(sections.now)) go(route) else sections.open(Section.TEAM, route)
    }

    /** The chat of the lead, where work begins. With [create] the dialog for a task is open there. */
    fun openLead(create: Boolean = false) {
        val bots = all.bots.value?.bots.orEmpty().filter { it.closed == null && it.taskId != null }
        val lead = bots.firstOrNull { it.lead } ?: bots.firstOrNull()
        val chat = lead?.taskId
        if (chat != null) openChat(chat, lead.name, create) else sections.open(Section.TEAM)
    }
}

/** One screen. A [whole] one has all of the phone: neither the row at the top nor the bar at the bottom. */
inline fun <reified T : Any> NavGraphBuilder.screen(whole: Boolean = false, noinline content: @Composable (NavBackStackEntry) -> Unit) =
    destination(
        ComposeNavigatorDestinationBuilder(provider[ComposeNavigator::class], T::class, emptyMap()) { Page(whole, it) { content(it) } }.apply {
            enterTransition = { EnterTransition.None }
            exitTransition = { ExitTransition.None }
            popEnterTransition = { EnterTransition.None }
            popExitTransition = { ExitTransition.None }
        },
    )
