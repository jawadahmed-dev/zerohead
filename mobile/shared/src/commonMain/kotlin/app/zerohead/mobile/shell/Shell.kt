package app.zerohead.mobile.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.zerohead.mobile.account.ACCOUNT_PATH
import app.zerohead.mobile.character.LocalCast
import app.zerohead.mobile.data.CompanyChanges
import app.zerohead.mobile.data.KnownCompanies
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.telemetry
import app.zerohead.mobile.desktop.DesktopCompany
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.model.TelemetryStatus
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.data.HoldBanner
import app.zerohead.mobile.screens.home.HomeRoute
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.start.FirstCompanyScreen
import app.zerohead.mobile.screens.start.ReachScreen
import app.zerohead.mobile.theme.Zh
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Everything behind an open computer. */
@Composable
fun Shell(phone: Phone) {
    val computer = phone.computer
    val scope = rememberCoroutineScope()
    val connection by computer.rpc.state.collectAsStateWithLifecycle()
    // The phone may have slept for hours, and then the socket is dead without knowing it.
    LifecycleResumeEffect(computer) {
        val check = scope.launch { computer.rpc.checkAlive() }
        onPauseOrDispose { check.cancel() }
    }
    val companies = rememberLive(computer, "companies", CompanyChanges::list) { computer.companies() }
    val levels = rememberLevels(computer)
    val telemetry = rememberLive(computer, "telemetry", { false }, ask = levels.hasTelemetry) { computer.telemetry.status() }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val current = rememberSaveable(saver = keepSection) { mutableStateOf(Section.TODAY) }
    val sections = remember { Sections(current) }
    var startingFirst by remember(computer) { mutableStateOf(false) }
    val all = companies.value
    if (connection is ConnectionState.Blocked || (all == null && connection !is ConnectionState.Connected)) return ReachScreen(phone, connection)
    val notifications = phone.account.notifications
    val desk = LocalDesk.current
    val asked = remember(notifications, desk) { desk?.pressed ?: notifications?.phone?.pressed ?: MutableStateFlow<Pressed?>(null) }
    val pressed by asked.collectAsStateWithLifecycle()
    // One about the account is taken before it comes here.
    val to = pressed?.takeIf { it.path != ACCOUNT_PATH }
    // The account opens that computer in place of this one (`Account.openSender`).
    val elsewhere = to?.computer != null && to.computer != phone.stage.computer.id && phone.account.member != null
    var arriving by remember { mutableStateOf(false) }
    LaunchedEffect(to, elsewhere, all != null, connection is ConnectionState.Connected) {
        if (to == null || elsewhere) return@LaunchedEffect
        if (all.isNullOrEmpty() || connection !is ConnectionState.Connected) return@LaunchedEffect
        val shown = (all.firstOrNull { it.id == chosen } ?: all.first()).id
        var found: Link? = null
        while (found == null) found = try {
            findLink(computer, listOf(shown) + all.map { it.id }, to)
        } catch (error: CancellationException) {
            throw error
        } catch (_: LostError) {
            // The phone slept, and the connection was dead without knowing it. That says nothing about the place.
            delay(1.seconds)
            null
        } catch (_: Exception) {
            Link(Section.INBOX)
        }
        val link = found
        chosen = link.company?.takeIf { id -> all.any { it.id == id } } ?: shown
        sections.open(link.section, link.route)
        arriving = true
        asked.value = null
    }
    LaunchedEffect(arriving) {
        if (!arriving) return@LaunchedEffect
        snapshotFlow { sections.waiting }.first { it == null }
        // The place is drawn one frame after it was opened.
        repeat(2) { withFrameNanos { } }
        arriving = false
    }
    // Google may give the app another address, and the service or the computer may have forgotten it.
    LaunchedEffect(notifications, connection is ConnectionState.Connected) {
        if (connection is ConnectionState.Connected) {
            val _ = runCatching { notifications?.repeat(phone.stage.signIn, computer) }
            val _ = runCatching { phone.account.sealApart() }
        }
    }
    // Pressed in the switcher while another computer was open.
    val places = LocalPlaces.current
    val wanted = places?.wanted ?: phone.account.wanted
    val asksFor = wanted.at?.takeIf { it.computer == phone.stage.computer.id }?.company
    LaunchedEffect(asksFor, all != null) {
        if (asksFor == null || all == null) return@LaunchedEffect
        if (all.any { it.id == asksFor }) chosen = asksFor
        wanted.at = null
    }
    // A phone that was paired with a code has no list of computers. In a window no computer has a sign-in of its own.
    val listed = places != null || !phone.stage.signIn.paired
    LaunchedEffect(all, listed) { if (all != null && listed) KnownCompanies(phone.platform.settings).keep(phone.stage.computer.id, all) }
    val company = all?.let { list -> list.firstOrNull { it.id == asksFor } ?: list.firstOrNull { it.id == chosen } ?: list.firstOrNull() }
    if (company != null && !startingFirst) {
        // Another company is another shell: no screen, list or draft of the one before stays.
        key(company.id) {
            if (Zh.desk) DesktopCompany(phone, company, all, sections, connection, levels, telemetry) { chosen = it }
            else OpeningOver(to != null || arriving, to?.computer?.let { phone.account.member?.state?.value?.computer(it)?.name } ?: phone.stage.computer.name, connection, computer.rpc::retryNow, { asked.value = null }) {
                CompanyShell(phone, company, all, sections, connection, levels, telemetry) { chosen = it }
            }
        }
        return
    }
    if (all != null) {
        if (company == null && sections.now == Section.SETTINGS) {
            // The computer's own settings, such as connecting a tool, need no company.
            val none = Company("", phone.stage.computer.name)
            if (Zh.desk) DesktopCompany(phone, none, emptyList(), sections, connection, levels, telemetry) {}
            else CompanyShell(phone, none, emptyList(), sections, connection, levels, telemetry) {}
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TelemetryNotice(computer, levels, telemetry, sections)
                Box(Modifier.weight(1f)) {
                    FirstCompanyScreen(phone, { sections.open(Section.SETTINGS, AgentToolsRoute) }, { startingFirst = true }) { made, destination ->
                        companies.value = all.filterNot { it.id == made.id } + made
                        chosen = made.id
                        if (destination != null) sections.open(Section.TEAM, destination)
                        startingFirst = false
                        companies.refresh()
                    }
                }
                if (company == null) Button("Settings", Modifier.align(Alignment.CenterHorizontally)) { sections.open(Section.SETTINGS) }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Screen { item { companies.error?.let { Failed(it, onRetry = companies::refresh) } ?: Loading("Loading your companies…") } }
    }
}

@Composable
private fun CompanyShell(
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

    CompositionLocalProvider(LocalCast provides all.cast, LocalTelemetry provides telemetry) {
        val section = sections.now
        kept.SaveableStateProvider(section.name) {
            // Each section has a way back of its own, which is still there when it is opened again.
            val nav = rememberNavController()
            val here = remember(company, companies, all, levels, nav) { Here(phone, company, companies, api, levels, all, sections, nav, choose = onCompany) }
            val at by nav.currentBackStackEntryAsState()
            val first = at != null && nav.previousBackStackEntry == null
            val notice = rememberNotice(connection)
            val frame: Frame = { whole, entry, content ->
                // A page of a computer needs all of the phone.
                val browsing = entry.destination.hasRoute<BrowserRoute>()
                val inCompany = company.id.isNotEmpty()
                // The landscape of Today reaches the edge of the phone, under the row at the top.
                val under = inCompany && entry.destination.hasRoute<HomeRoute>()
                // While something is typed the keyboard has the place of the bar.
                val bar = inCompany && !whole && WindowInsets.ime.getBottom(LocalDensity.current) == 0
                val cover = remember { TopCover() }
                val density = LocalDensity.current
                var topRoom by remember { mutableStateOf(0.dp) }
                val top: @Composable () -> Unit = {
                    if (inCompany && !whole) TopOfApp(here, cover.takeIf { under })
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        if (!whole) Notices(notice, computer.rpc::retryNow)
                        if (!browsing) TelemetryNotice(computer, levels, telemetry, sections)
                        if (!browsing) HoldBanner(computer, levels, sections, inCompany = inCompany)
                    }
                }
                Box(Modifier.fillMaxSize().imePadding()) {
                    Column(Modifier.fillMaxSize()) {
                        if (!under) top()
                        Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                            CompositionLocalProvider(LocalBarRoom provides if (bar) barRoom() else 0.dp, LocalTopRoom provides if (under) topRoom else 0.dp, LocalTopCover provides cover) {
                                Box(Modifier.weight(1f)) { content() }
                            }
                            if (whole) Notices(notice, computer.rpc::retryNow)
                        }
                    }
                    if (under) Column(Modifier.onSizeChanged { topRoom = with(density) { it.height.toDp() } }) { top() }
                    if (bar) BottomBar(here, Modifier.align(Alignment.BottomCenter))
                }
            }
            val still = Zh.still
            CompositionLocalProvider(LocalFrame provides frame) {
                NavHost(
                    nav, section.root, Modifier.fillMaxSize(),
                    predictivePopEnterTransition = { edge -> swipeIn(edge, still) },
                    predictivePopExitTransition = { edge -> swipeOut(edge, still) },
                ) { allScreens(here) }
            }
            LaunchedEffect(sections.waiting) {
                sections.waiting?.let {
                    sections.waiting = null
                    nav.navigate(it)
                }
            }
            // The first screen of a section leads back to Today, and Today out of the app.
            Back(first && section != Section.TODAY) { sections.open(Section.TODAY) }
        }
    }
}

/** By its name, which every phone can keep. A section a later version does not have becomes Today. */
private val keepSection = Saver<MutableState<Section>, String>({ it.value.name }, { name -> mutableStateOf(Section.entries.find { it.name == name } ?: Section.TODAY) })
