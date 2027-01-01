package app.zerohead.mobile.screens.browser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.zerohead.mobile.data.BrowserChanges
import app.zerohead.mobile.data.BrowserFrame
import app.zerohead.mobile.data.browser
import app.zerohead.mobile.data.words
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.PageKeys
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.mouse
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.lib.PageView
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.BrowserWatch
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.decodeToImageBitmap

/** What the stage knows of its picture. */
@Stable
internal class StageAbout {
    var page by mutableStateOf<Size?>(null)
    var words by mutableStateOf("")
}

/** What came last, and how. */
private class Picture(val image: ImageBitmap, val page: Size)

/**
 * The live page. Two fingers zoom and move it. With one the owner uses it once it is his: a press is a
 * click, a drag scrolls, and holding first drags something in the page. Before that one finger moves it too.
 */
@Composable
internal fun BrowserStage(
    here: Here, session: BrowserSession, modifier: Modifier, send: (PageInput) -> Unit, flat: Boolean,
    /** The screen around it says how the picture comes, and gives the page a frame of its shape. */
    about: StageAbout? = null,
) {
    var picture by remember(here.api) { mutableStateOf<Picture?>(null) }
    var how by remember(here.api) { mutableStateOf<BrowserWatch?>(null) }
    var problem by remember(here.api) { mutableStateOf<String?>(null) }
    // Raised to watch again when the computer dropped this phone: another conversation took the browser.
    var round by remember(here.api) { mutableIntStateOf(0) }
    var counted by remember(here.api) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(here.api, session.active, round, lifecycle) {
        if (!session.active) {
            picture = null
            how = null
            return@LaunchedEffect
        }
        // Not in the background: each picture costs data, and the computer only makes them for who looks.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            here.computer.rpc.state.map { it is ConnectionState.Connected }.distinctUntilChanged().collectLatest { connected ->
                if (!connected) return@collectLatest
                counted = false
                problem = null
                try {
                    watch(here, { how = it }) { picture = it }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    problem = error.words("Could not start live browser stream.")
                }
            }
        }
    }
    LaunchedEffect(how != null, session.watchers) {
        if (how == null) return@LaunchedEffect
        if (session.watchers > 0) counted = true
        else if (counted) {
            counted = false
            round++
        }
    }

    val view = remember(here.api) { mutableStateOf(PageView()) }
    picture?.page?.let { page -> LaunchedEffect(page) { view.value = view.value.with(page = page); about?.page = page } }
    val use by rememberUpdatedState(send)
    val haptics = LocalHapticFeedback.current
    val stage = Zh.colors.hover
    val desk = LocalDesk.current
    val held = remember(desk) { desk?.let { PageKeys(it.keys.mac, it.files::copiedText) } }
    val keyboard = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    if (desk != null) {
        LaunchedEffect(typing) { desk.keys.lent = typing }
        DisposableEffect(desk) { onDispose { desk.keys.lent = false } }
    }
    val focus = LocalFocusManager.current
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(stage), Alignment.Center) {
            val shown = picture
            Canvas(
                Modifier.fillMaxSize().onSizeChanged { view.value = view.value.with(stage = it.toSize()) }
                    .semantics { contentDescription = if (session.mine) "Interactive managed browser viewport. Press or type to control." else "Live managed browser viewport" }
                    .then(
                        if (desk == null || held == null) Modifier.pointerInput(session.mine) { fingers(view, session.mine, haptics) { use(it) } }
                        else if (!session.mine) Modifier
                        else Modifier.pointerInput(desk) { mouse({ view.value }, desk.keys.mac, { val _ = keyboard.requestFocus() }) { use(it) } }
                            .onPreviewKeyEvent { event ->
                                // Esc is the way out for who has no mouse. The menu sends one to the page.
                                if (desk.keys.pressed(Shortcut.CLOSE, event)) focus.clearFocus() else held.take(event)?.let(use)
                                true
                            }.focusRequester(keyboard).onFocusChanged { typing = it.isFocused }.focusable()
                    ),
            ) {
                val now = view.value
                if (shown != null && now.scale > 0f) drawImage(
                    shown.image, IntOffset.Zero, IntSize(shown.image.width, shown.image.height),
                    IntOffset(now.topLeft.x.roundToInt(), now.topLeft.y.roundToInt()),
                    IntSize((now.page.width * now.scale).roundToInt(), (now.page.height * now.scale).roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
            if (shown == null) Note(problem ?: when {
                !session.active -> "No active Chromium window is running for this session."
                how != null -> "Waiting for the next browser frame…"
                else -> "Connecting to live browser stream…"
            }, Modifier.padding(Sides))
            if (typing) Box(Modifier.matchParentSize().border(2.dp, Zh.colors.text))
            if (view.value.zoom > 1f) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Zh.colors.raised, ControlShape)) {
                PlainButton("Whole page") { view.value = view.value.copy(zoom = 1f, shift = Offset.Zero) }
            }
        }
        val watching = listOfNotNull(how?.let { "Up to ${it.fps} pictures a second" }, "${session.watchers} ${if (session.watchers == 1) "viewer" else "viewers"}").joinToString(" · ")
        if (about != null) SideEffect { about.words = watching }
        if (!flat && (about == null || session.mine)) Note(
            if (session.mine && desk != null) if (typing) "Your keyboard is in the page. Esc gives it back to the app." else "Press the page to use it with your mouse and keyboard."
            else if (session.mine) "Two fingers zoom. Hold, then move, to drag something."
            else watching,
            Modifier.padding(horizontal = Sides, vertical = 6.dp).then(if (session.mine) Modifier else Modifier.navigationBarsPadding()),
        )
    }
}

/** Shows the pictures that come until it is cancelled. */
private suspend fun watch(here: Here, started: (BrowserWatch) -> Unit, show: (Picture) -> Unit): Unit = coroutineScope {
    val api = here.api.browser
    val claim = api.claim()
    val frames = Channel<BrowserFrame>(Channel.CONFLATED)
    launch(start = CoroutineStart.UNDISPATCHED) {
        here.computer.rpc.events.collect { event -> BrowserChanges.frame(event, here.company.id)?.let { frames.trySend(it) } }
    }
    launch {
        for (frame in frames) {
            // One that cannot be read is left out. The next one makes up for it.
            val image = withContext(Dispatchers.Default) { runCatching { Base64.decode(frame.base64).decodeToImageBitmap() }.getOrNull() } ?: continue
            val known = frame.width > 0 && frame.height > 0
            show(Picture(image, if (known) Size(frame.width.toFloat(), frame.height.toFloat()) else Size(image.width.toFloat(), image.height.toFloat())))
        }
    }
    try {
        started(api.watch())
        awaitCancellation()
    } finally {
        if (api.owns(claim) && here.computer.rpc.state.value is ConnectionState.Connected) withContext(NonCancellable) {
            val _ = withTimeoutOrNull(2_000) { runCatching { api.unwatch() } }
        }
    }
}

private enum class Finger { LIFTED, MOVED, SECOND, HELD }

private suspend fun PointerInputScope.fingers(
    view: MutableState<PageView>, uses: Boolean, haptics: HapticFeedback, send: (PageInput) -> Unit,
) = awaitEachGesture {
    val first = awaitFirstDown()
    first.consume()
    val start = view.value.onPage(first.position)
    when (firstMove(first.position)) {
        Finger.LIFTED -> if (uses && start != null) send(PageInput.Click(start))
        Finger.SECOND -> twoFingers(view)
        Finger.MOVED -> if (uses && start != null) scroll(view, start, send) else twoFingers(view)
        Finger.HELD -> if (uses && start != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            drag(view, start, send)
        } else twoFingers(view)
    }
}

/** What the finger that came down does first. */
private suspend fun AwaitPointerEventScope.firstMove(from: Offset): Finger = try {
    withTimeout(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val event = awaitPointerEvent()
            val down = event.changes.filter { it.pressed }
            event.changes.forEach { it.consume() }
            when {
                down.isEmpty() -> return@withTimeout Finger.LIFTED
                down.size > 1 -> return@withTimeout Finger.SECOND
                (down.single().position - from).getDistance() > viewConfiguration.touchSlop -> return@withTimeout Finger.MOVED
            }
        }
        @Suppress("UNREACHABLE_CODE") Finger.LIFTED
    }
} catch (_: PointerEventTimeoutCancellationException) {
    Finger.HELD
}

private suspend fun AwaitPointerEventScope.twoFingers(view: MutableState<PageView>) {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.none { it.pressed }) return
        view.value = view.value.moved(event.calculateCentroid(useCurrent = false).takeIf { it.isValid() } ?: Offset.Zero, event.calculatePan(), event.calculateZoom())
        event.changes.forEach { it.consume() }
    }
}

private suspend fun AwaitPointerEventScope.scroll(view: MutableState<PageView>, at: Offset, send: (PageInput) -> Unit) {
    while (true) {
        val event = awaitPointerEvent()
        val down = event.changes.filter { it.pressed }
        if (down.isEmpty()) return
        if (down.size > 1) return twoFingers(view)
        val by = down.single().positionChange()
        down.single().consume()
        if (by != Offset.Zero && view.value.scale > 0f) send(PageInput.Scroll(at, -by / view.value.scale))
    }
}

private suspend fun AwaitPointerEventScope.drag(view: MutableState<PageView>, from: Offset, send: (PageInput) -> Unit) {
    var last = from
    send(PageInput.Down(from))
    try {
        while (true) {
            val event = awaitPointerEvent()
            val down = event.changes.firstOrNull { it.pressed } ?: return
            val at = view.value.nearest(down.position)
            event.changes.forEach { it.consume() }
            if (at != last) send(PageInput.Move(at))
            last = at
        }
    } finally {
        // Also when the gesture is taken away, or the page would keep the button down.
        send(PageInput.Up(last))
    }
}
