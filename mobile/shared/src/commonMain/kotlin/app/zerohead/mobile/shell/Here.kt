package app.zerohead.mobile.shell

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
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
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.AgentsState
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.parts.NotHere
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.ChatsRoute
import app.zerohead.mobile.screens.connectors.ConnectorsRoute
import app.zerohead.mobile.screens.approvals.ApprovalsRoute
import app.zerohead.mobile.screens.home.HomeRoute
import app.zerohead.mobile.screens.inbox.InboxRoute
import app.zerohead.mobile.screens.memory.MemoryRoute
import app.zerohead.mobile.screens.memory.SkillsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.tasks.TasksRoute
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.screens.work.ActivityRoute
import app.zerohead.mobile.screens.work.GraphRoute
import app.zerohead.mobile.screens.work.MediaRoute
import app.zerohead.mobile.screens.work.ProjectsRoute
import app.zerohead.mobile.screens.work.RoutinesRoute
import app.zerohead.mobile.screens.work.ViewsRoute
import app.zerohead.mobile.theme.Appearance

/** This phone with the computer it opened: what is the same in every company. */
@Stable
class Phone(val account: Account, val stage: Stage.Open, val appVersion: String, val appearance: Appearance) {
    val computer: Computer get() = stage.api

    /** Tints the whole app. Null while no company is open. */
    var agentsState by mutableStateOf<AgentsState?>(null)

    /** The version whose "What's new" was put away. */
    var newsPutAway by mutableStateOf<String?>(null)
}

/**
 * The places of the app that keep their own way back: the four at the bottom, everything under More,
 * and Chats. Each starts with [root] and keeps what was opened over it.
 */
enum class Section(val label: String, val icon: ImageVector, val root: Any) {
    HOME("Home", Lucide.House, HomeRoute),
    INBOX("Inbox", Lucide.Inbox, InboxRoute),
    TASKS("Tasks", Lucide.ListChecks, TasksRoute),
    TEAM("Team", Lucide.Users, TeamRoute),

    // More, in the order of the menu.
    SKILLS("Skills", Lucide.BookMarked, SkillsRoute),
    MEMORY("Memory", Lucide.BookOpen, MemoryRoute()),
    GRAPH("Graph", Lucide.Waypoints, GraphRoute),
    ROUTINES("Routines", Lucide.Repeat, RoutinesRoute),
    VIEWS("Views", Lucide.PanelsTopLeft, ViewsRoute),
    MEDIA("Media", Lucide.Images, MediaRoute),
    PROJECTS("Projects", Lucide.FolderGit2, ProjectsRoute),
    SPENDING("Spending", Lucide.Wallet, SpendingRoute),
    CONNECTORS("Connectors", Lucide.Plug, ConnectorsRoute),
    ACTIVITY("Activity", Lucide.Activity, ActivityRoute),
    APPROVALS("Approvals", Lucide.ClipboardCheck, ApprovalsRoute),
    SETTINGS("Settings", Lucide.Settings, SettingsRoute()),

    /** The other view of the company. It has no bar at the bottom. */
    CHATS("Chats", Lucide.MessagesSquare, ChatsRoute),
    ;

    val inBar: Boolean get() = ordinal <= TEAM.ordinal
    val inMore: Boolean get() = this != CHATS && !inBar
}

/** Which section is on the screen, for the whole computer. */
@Stable
class Sections internal constructor(private val current: androidx.compose.runtime.MutableState<Section>, private val work: androidx.compose.runtime.MutableState<Section>) {
    val now: Section get() = current.value

    /** Where Workspace was left. */
    val lastWork: Section get() = work.value

    /** Opened over the section as soon as it is there. */
    internal var waiting by mutableStateOf<Any?>(null)

    fun open(section: Section, over: Any? = null) {
        waiting = over
        current.value = section
        if (section != Section.CHATS) work.value = section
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
    /** Shows another company. Nothing of this one stays. */
    val choose: (String) -> Unit,
) {
    val computer: Computer get() = phone.computer

    /** Named for the company, so a switch never shows what belongs to another one. */
    fun key(name: String) = "${company.id}/$name"

    /** Opens [route] over this screen. A second press while it opens does nothing. */
    fun go(route: Any) {
        if (settled) nav.navigate(route)
    }

    /** Opens [route] in place of this screen, such as a new task after it was written. */
    fun replace(route: Any) {
        if (!settled) return
        nav.popBackStack()
        nav.navigate(route)
    }

    fun back() {
        if (settled) nav.popBackStack()
    }

    /** The way back for the top of a screen, or null for the first one of its section. */
    val onBack: (() -> Unit)? get() = if (nav.previousBackStackEntry != null) ::back else null

    private val settled: Boolean get() = nav.currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false

    /** A conversation, in Chats, where its way back is the list of bots. */
    fun openChat(task: String, bot: String) {
        val route = ChatRoute(task, bot)
        if (sections.now == Section.CHATS) go(route) else sections.open(Section.CHATS, route)
    }
}

/**
 * One screen. [place] is what the row at the top calls it. Null leaves that row out, for a screen
 * that says its own name and has nothing to do with a new task.
 */
inline fun <reified T : Any> NavGraphBuilder.screen(place: String?, noinline content: @Composable (NavBackStackEntry) -> Unit) =
    destination(
        ComposeNavigatorDestinationBuilder(provider[ComposeNavigator::class], T::class, emptyMap()) { content(it) }.apply {
            label = place
            enterTransition = { EnterTransition.None }
            exitTransition = { ExitTransition.None }
            popEnterTransition = { EnterTransition.None }
            popExitTransition = { ExitTransition.None }
        },
    )

/** A screen that is not built yet. It says so, and nothing on it pretends to work. */
inline fun <reified T : Any> NavGraphBuilder.notHere(here: Here, title: String, place: String? = title) =
    screen<T>(place) { NotHere(title, here.onBack) }
