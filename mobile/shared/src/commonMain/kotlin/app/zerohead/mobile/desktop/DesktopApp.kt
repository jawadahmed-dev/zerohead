package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.zerohead.mobile.character.CharacterStage
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.platform.rememberStill
import app.zerohead.mobile.screens.data.DataLayer
import app.zerohead.mobile.data.WantedCompany
import app.zerohead.mobile.screens.data.RemoveEntry
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.shell.Shell
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.ZeroheadTheme
import app.zerohead.mobile.theme.Zh
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

/** Finds the zerohead on this computer, and on Windows also the ones inside Linux. */
interface Finder {
    /** The one with this [Place.id], without looking whether it is there. Null when no such one can be. */
    fun remembered(id: String): Place?

    /** Tells [found] what there is so far, each time it knows more. */
    suspend fun look(found: (List<Place>) -> Unit)
}

/** Which computer the window shows, and which there are on this one. The choice outlives the app. */
@Stable
class DesktopState(private val finder: Finder, private val settings: SettingsStore) {
    private var chosen by mutableStateOf(settings.get(CHOSEN))
    internal val chosenId: String? get() = chosen

    /**
     * The one on this computer that was open last without a choice, because it was the only one. It opens at
     * once: whether Linux on Windows has another one is only known later, and then that one is in the switcher.
     */
    private var alone by mutableStateOf(settings.get(ALONE))

    /** What was found on this computer. The one of last time is taken to be there until the search is over. */
    var local by mutableStateOf(listOfNotNull(chosen?.let(finder::remembered)))
        private set

    var looking by mutableStateOf(true)
        private set

    /** The owner works with another computer, so nothing is looked for here. */
    private var usesOther by mutableStateOf(settings.get(ELSEWHERE) != null)
    var elsewhere: Boolean
        get() = usesOther
        set(value) {
            usesOther = value
            settings.set(ELSEWHERE, if (value) "yes" else null)
        }

    internal var turn by mutableIntStateOf(0)
        private set

    /** Something was set up here. */
    fun lookAgain() {
        elsewhere = false
        turn++
    }

    /** Looks once, and then every few seconds until there is one. */
    suspend fun look() {
        if (elsewhere) {
            looking = false
            return
        }
        looking = true
        while (true) {
            val last = chosen?.let(finder::remembered)
            var found = emptyList<Place>()
            finder.look { places ->
                found = places
                // One that is opened now is not taken away under the owner.
                local = merge(places, last)
            }
            looking = false
            // The one of last time says by itself that it is not running, and connects when it is.
            if (found.isNotEmpty() || last != null) return
            delay(3.seconds)
        }
    }

    private fun merge(places: List<Place>, last: Place?): List<Place> {
        val before = local.associateBy { it.id }
        val all = places.map { before[it.id] ?: it }
        return if (last == null || all.any { it.id == last.id }) all else all + (before[last.id] ?: last)
    }

    /** The zerohead on this computer that the account is about: the one the owner opens, or the first. */
    internal val here: Place? get() = local.firstOrNull { it.here && it.id == chosen } ?: local.firstOrNull { it.here }

    /** Nothing is at [place] any more. It is not waited for, and one can be set up again. */
    internal fun forget(place: Place) {
        if (chosen == place.id) chosen = null
        if (alone == place.id) alone = null
        forget(settings, place.id)
        local = local.filter { it.id != place.id }
        turn++
    }

    internal val wanted = WantedCompany()

    fun show(place: Place, company: String? = null) {
        wanted.of(place.id, company)
        chosen = place.id
        settings.set(CHOSEN, place.id)
    }

    /** The one to show of [all], or null while the owner has to say or there is none. Without a word it is the only one on this computer. */
    internal fun now(all: List<Place>): Place? = all.firstOrNull { it.id == chosen } ?: all.firstOrNull { it.here && it.id == alone } ?: (local.singleOrNull() ?: all.singleOrNull()).takeIf { !looking }

    internal fun opened(place: Place) {
        if (chosen != null || !place.here || alone == place.id) return
        alone = place.id
        settings.set(ALONE, place.id)
    }

    internal companion object {
        private const val CHOSEN = "zerohead.computer"
        private const val ALONE = "zerohead.only_computer"
        private const val ELSEWHERE = "zerohead.agents_elsewhere"

        /** The zerohead at the place [id] was removed. The app no longer waits for it, and offers to set one up. */
        fun forget(settings: SettingsStore, id: String) {
            for (name in listOf(CHOSEN, ALONE)) if (settings.get(name) == id) settings.set(name, null)
            UsedServices(settings).forget(id)
        }
    }
}

/** What the switcher at the top shows. */
internal class Places(
    val all: List<Place>,
    val now: Place?,
    val manage: (() -> Unit)?,
    val localOnly: Boolean,
    /** Sets up the one that is shown again. Null where this app cannot. */
    val repair: (suspend () -> Unit)?,
    val wanted: WantedCompany,
    /** At one of its companies, when that was pressed. */
    val show: (Place, company: String?) -> Unit,
)

/**
 * What goes on while the window is closed: looking for zerohead, and passing on its notices. It
 * stands beside the window and not in it, because a window that is not seen draws nothing.
 */
@Composable
fun DesktopBackground(desk: Desk, state: DesktopState, gate: AccountGate = NoAccountYet) {
    LaunchedEffect(state, state.turn) { state.look() }
    gate.Background(desk)
    RestartInAPause(desk)
    // The one that is shown, or else the first: all of them at once could say the same thing twice.
    (state.local.firstOrNull { it.id == state.chosenId } ?: state.local.firstOrNull())?.let { place ->
        ListenToNotices(place, desk, { state.local.filter { it.here && it.id != place.id } }) { state.show(it) }
    }
}

/**
 * The whole desktop app inside its window. `main` makes the [platform], the [desk] and the [state],
 * and says who stands at the [gate]. [paintOn] is for tests.
 */
@Composable
fun DesktopApp(platform: Platform, desk: Desk, state: DesktopState, gate: AccountGate = NoAccountYet, paintOn: CoroutineDispatcher = Dispatchers.Default) {
    val appearance = remember(platform) { Appearance(platform.settings) }
    ZeroheadTheme(appearance.dark(isSystemInDarkTheme()), appearance.look, rememberStill() || desk.slow, desk = true) {
        remember(desk) { desk.seen.also { it.begin() } }
        CompositionLocalProvider(LocalDesk provides desk, LocalLifecycleOwner provides desk.seen) {
            CharacterStage(paintOn) {
                Box(Modifier.fillMaxSize().background(Zh.colors.page).onPreviewKeyEvent(desk.keys::before).onKeyEvent(desk.keys::after)) {
                    DataLayer(desk, state, gate) { gate.Gate(state.here) { Opened(platform, appearance, state, gate) } }
                    QuitQuestion(desk)
                }
            }
        }
    }
}

@Composable
private fun Opened(platform: Platform, appearance: Appearance, state: DesktopState, gate: AccountGate) {
    val all = state.local + gate.others
    val now = state.now(all)
    val kept = rememberSaveableStateHolder()
    if (now == null) return Nowhere(all, state)
    LaunchedEffect(now) { state.opened(now) }
    // Another computer is another one of these. Its company, what is open and what is half written
    // are kept until it is opened again, and nothing of one is ever seen in another.
    key(now.id) {
        kept.SaveableStateProvider(now.id) {
            val phone = rememberLocalPhone(platform, now, appearance, gate.owner)
            // The computer may have slept, and then the connection is dead without knowing it.
            val typing = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(phone, typing) { if (typing) phone.computer.rpc.checkAlive() }
            CompositionLocalProvider(LocalPlaces provides Places(all, now, gate.manage, gate.owner == null, gate.repair(now), state.wanted, state::show)) { Shell(phone) }
        }
    }
}

/** Before there is a computer to show: it is looked for, there is none, or the owner says which. */
@Composable
private fun Nowhere(all: List<Place>, state: DesktopState) {
    if (all.isEmpty() && state.looking) return Box(Modifier.fillMaxSize(), Alignment.Center) { Loading("Opening zerohead…") }
    if (all.isEmpty()) return Frame("zerohead is not running", "On this computer") {
        Card(pad = 20.dp) {
            Text("Start zerohead on this computer. This opens by itself as soon as it runs.", color = Zh.colors.textSecondary)
        }
        RemoveEntry()
    }
    Frame("Which one do you want to open?", "zerohead runs in more than one place on this computer") {
        Card { Column { all.forEachIndexed { at, place -> ListRow(place.name, place.note, { state.show(place) }, line = at < all.lastIndex) } } }
        Text("You can change this later, at the top left of the window.", style = Zh.type.small, color = Zh.colors.textMuted)
    }
}

/** The buttons for another computer, where this one cannot be reached. */
@Composable
internal fun OtherPlaces() {
    val places = LocalPlaces.current ?: return
    val others = places.all.filter { it.id != places.now?.id }
    if (others.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Or open another computer", style = Zh.type.small, color = Zh.colors.textMuted)
        Actions { for (place in others) Button(place.name, kind = ButtonKind.GHOST, icon = Lucide.Monitor) { places.show(place, null) } }
    }
}
