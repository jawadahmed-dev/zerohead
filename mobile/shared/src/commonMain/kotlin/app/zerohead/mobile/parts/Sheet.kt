package app.zerohead.mobile.parts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.zerohead.mobile.desktop.LocalMainKey
import app.zerohead.mobile.desktop.MainKey
import app.zerohead.mobile.desktop.OverTheDesk
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.StillSeen
import app.zerohead.mobile.desktop.dialogKeys
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.platform.OverTheApp
import app.zerohead.mobile.platform.overTheApp
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh

/** The picture follows the stakes: BIG for a first start, CALM for what stops, deletes or removes. */
enum class SheetTone { BIG, NORMAL, CALM, PICKER, ONBOARDING }

/** A longer title is set smaller, so it never pushes the line under it out of the window. */
private const val LONG_TITLE_CHARS = 90

/** Half a ticket: two corners are round, and at the tear a notch is cut out of each edge. */
private class HalfTicket(private val top: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val r = 16.dp.toPx()
        val n = 9.dp.toPx()
        val (w, h) = size
        val path = Path().apply {
            if (top) {
                moveTo(0f, r)
                arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
                lineTo(w - r, 0f)
                arcTo(Rect(w - 2 * r, 0f, w, 2 * r), 270f, 90f, false)
                lineTo(w, h - n)
                arcTo(Rect(w - n, h - n, w + n, h + n), 270f, -90f, false)
                lineTo(n, h)
                arcTo(Rect(-n, h - n, n, h + n), 0f, -90f, false)
            } else {
                moveTo(n, 0f)
                lineTo(w - n, 0f)
                arcTo(Rect(w - n, -n, w + n, n), 180f, -90f, false)
                lineTo(w, h - r)
                arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
                lineTo(r, h)
                arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
                lineTo(0f, n)
                arcTo(Rect(-n, -n, n, n), 90f, -90f, false)
            }
            close()
        }
        Outline.Generic(path)
    }
}

private val TopHalf = HalfTicket(top = true)
private val Stub = HalfTicket(top = false)
private val Pad = 22.dp

/**
 * The app's one dialog, a ticket (DESIGN.md, "Dialogs"): the ridge, what it is about, a dotted tear
 * line, and the decision on the stub. The middle scrolls and the stub never does. Show it with
 * `if (open) Sheet(…)`. [busy] keeps it open until what was pressed is through.
 */
@Composable
fun Sheet(
    title: String,
    onClose: () -> Unit,
    /** What it is about, in a line under the title. */
    lead: String? = null,
    tone: SheetTone = SheetTone.NORMAL,
    /** For browsing: 560 wide instead of 430, where there is room. */
    large: Boolean = false,
    busy: Boolean = false,
    /** The way out, on the left. */
    out: (@Composable () -> Unit)? = null,
    /** A quieter action: the last line above the tear. */
    more: (@Composable () -> Unit)? = null,
    /** Why the action did not work, above the buttons, so it is never scrolled out of view. */
    error: String? = null,
    /** The main button, last on the right. Another one can stand before it. */
    main: (@Composable () -> Unit)? = null,
    /** On a computer: keys that do something in this dialog alone. */
    keys: Map<Shortcut, () -> Unit> = emptyMap(),
    /** Start at the title when this changes, such as when a form gives way to its review. */
    readingStep: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val overlay = Zh.colors.overlay
    val close = { if (!busy) onClose() }
    OverTheDesk()
    val mainKey = remember { MainKey() }
    // Ctrl+Enter presses its last button, wherever the focus is.
    val decides: (@Composable () -> Unit)? = main?.let { { CompositionLocalProvider(LocalMainKey provides mainKey) { it() } } }
    Dialog(close, overTheApp()) {
        OverTheApp()
        Turned(false) {
            BoxWithConstraints(
                Modifier.dialogKeys(mainKey, keys).fillMaxSize().background(overlay).pointerInput(busy) { detectTapGestures { close() } }.semantics { paneTitle = title },
                Alignment.Center,
            ) {
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                if (tone == SheetTone.PICKER || tone == SheetTone.ONBOARDING) {
                    val onboarding = tone == SheetTone.ONBOARDING
                    val panel = if (onboarding) Modifier.fillMaxSize() else Modifier.heightIn(max = if (typing) maxHeight else maxHeight * 0.72f)
                    PlainPanel(title, lead, close, busy, error, out, decides, onboarding,
                        Modifier.align(if (Zh.desk) Alignment.Center else Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp).then(panel),
                        content = { StillSeen { content() } },
                    )
                    return@BoxWithConstraints
                }
                val sky = when {
                    typing || maxHeight <= 430.dp -> Sky.NONE
                    maxHeight <= 560.dp -> Sky.LOW
                    else -> Sky.FULL
                }
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp), Alignment.Center) {
                    Ticket(
                        title, lead, tone, large, sky, scrolls = true, out, more, error, decides,
                        Modifier.widthIn(max = if (large) 560.dp else 430.dp).heightIn(max = 720.dp).pointerInput(Unit) { detectTapGestures {} },
                        readingStep = readingStep,
                        { StillSeen { content() } },
                    )
                }
            }
        }
    }
}

/** The bottom picker and onboarding use a flat surface with fixed actions. */
@Composable
private fun PlainPanel(
    title: String, lead: String?, close: () -> Unit, busy: Boolean, error: String?,
    out: (@Composable () -> Unit)?, main: (@Composable () -> Unit)?, onboarding: Boolean, modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Zh.colors
    // On a computer it stands in the middle of the window, so all of its corners show.
    val desk = Zh.desk
    val foot = if (desk) 14.dp else 0.dp
    val shape = if (onboarding || Zh.look.printed) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(14.dp, 14.dp, foot, foot)
    Column(modifier.fillMaxWidth().clip(shape)
        .background(if (onboarding) colors.page else colors.raised).pointerInput(Unit) { detectTapGestures {} }) {
        if (!onboarding && !desk) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
            .width(36.dp).height(3.dp).background(colors.line, RoundedCornerShape(3.dp)))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!onboarding) Text(title, Modifier.weight(1f).semantics { heading() }, Zh.type.field.copy(fontWeight = FontWeight(650)))
            else Box(Modifier.weight(1f))
            // The keyboard starts on what is asked for and not here. It has Esc, and the button below.
            IconButton(Lucide.X, if (onboarding || desk) "Close" else "Close model picker", Modifier.focusProperties { canFocus = !desk }, enabled = !busy, onClick = close)
        }
        Hairline()
        Column(Modifier.weight(1f, fill = onboarding).verticalScroll(rememberScrollState())
            .fillMaxWidth().padding(horizontal = 14.dp, vertical = if (onboarding) 14.dp else 6.dp)) {
            if (onboarding) {
                Text(title, Modifier.semantics { heading() }, Zh.type.ticketTitle)
                lead?.let { Note(it, Modifier.padding(top = 6.dp, bottom = 10.dp)) }
            }
            content()
        }
        Hairline()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            if (error != null) Alert(error, Modifier.padding(bottom = 6.dp))
            Decision(out, main)
        }
    }
}

/** The same ticket in the page, for a first start (`TicketPage`). The page scrolls, and not the ticket. */
@Composable
fun TicketPage(
    title: String,
    lead: String,
    modifier: Modifier = Modifier,
    out: (@Composable () -> Unit)? = null,
    error: String? = null,
    main: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Ticket(title, lead, SheetTone.BIG, false, Sky.FULL, scrolls = false, out, null, error, main, modifier.widthIn(max = 430.dp), content = content)

private enum class Sky { FULL, LOW, NONE }

@Composable
private fun Ticket(
    title: String,
    lead: String?,
    tone: SheetTone,
    large: Boolean,
    sky: Sky,
    scrolls: Boolean,
    out: (@Composable () -> Unit)?,
    more: (@Composable () -> Unit)?,
    error: String?,
    main: (@Composable () -> Unit)?,
    modifier: Modifier,
    readingStep: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val behind = Zh.colors.ticketSky(tone == SheetTone.CALM)
    val still = Zh.still || !scrolls
    val print = remember { Animatable(if (still) 1f else 0f) }
    val stub = remember { Animatable(if (still) 1f else 0f) }
    if (!still) {
        LaunchedEffect(Unit) { print.animateTo(1f, tween(420, easing = Ease)) }
        LaunchedEffect(Unit) { stub.animateTo(1f, tween(300, 160, Ease)) }
    }
    CompositionLocalProvider(LocalInTicket provides true) {
        val colors = Zh.colors
        Column(modifier.fillMaxWidth()) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth()
                    .drawWithContent { clipRect(bottom = size.height * print.value) { this@drawWithContent.drawContent() } }
                    .clip(TopHalf).background(colors.raised),
            ) {
                if (sky != Sky.NONE) Picture(behind, tone, large, sky == Sky.LOW, rises = scrolls)
                val body = Modifier.fillMaxWidth().then(
                    // The last lines fade into the tear while there is more to scroll to.
                    if (scrolls) {
                        val scroll = key(readingStep) { rememberScrollState() }
                        Modifier.weight(1f, fill = false).fadeOut().verticalScroll(scroll)
                    } else Modifier,
                )
                Column(body.padding(start = Pad, end = Pad, top = 16.dp, bottom = 22.dp)) {
                    Text(title, Modifier.semantics { heading() }, if (title.length > LONG_TITLE_CHARS) Zh.type.ticketTitleLong else Zh.type.ticketTitle)
                    if (lead != null) Text(lead, Modifier.padding(top = 8.dp), color = colors.textMuted)
                    content()
                    if (more != null) Box(Modifier.padding(top = 8.dp).offset(x = (-9).dp)) { more() }
                }
            }
            Column(
                Modifier.fillMaxWidth().graphicsLayer {
                    alpha = stub.value
                    translationY = -14.dp.toPx() * (1 - stub.value)
                }.clip(Stub).background(colors.raised)
                    .drawBehind { dots(colors.textMuted, 1.5.dp.toPx(), 1.1.dp, 8.dp, 18.dp.toPx(), size.width - 18.dp.toPx()) }
                    .heightIn(min = 68.dp).padding(start = Pad, end = Pad, top = 15.dp, bottom = 17.dp),
                Arrangement.Center,
            ) {
                if (error != null) Alert(error, Modifier.padding(bottom = 12.dp))
                Decision(out, main)
            }
        }
    }
}

@Composable
private fun Picture(sky: Color, tone: SheetTone, large: Boolean, low: Boolean, rises: Boolean) {
    val calm = tone == SheetTone.CALM
    val height: Dp? = if (low) 56.dp else if (calm) 78.dp else null
    val shape = if (tone == SheetTone.BIG) 430f / 160 else if (large) 560f / 130 else 430f / 118
    Ridge(
        sky,
        at = when (tone) {
            SheetTone.BIG -> 0.9f
            SheetTone.NORMAL -> 0.34f
            SheetTone.CALM -> 0.74f
            SheetTone.PICKER, SheetTone.ONBOARDING -> 0.34f
        },
        Modifier.fillMaxWidth().then(if (height != null) Modifier.height(height) else Modifier.aspectRatio(shape)),
        wide = if (calm) 820.dp else null,
        rises = rises,
    )
}

private fun Modifier.fadeOut() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(
        Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - 20.dp.toPx(), size.height - 4.dp.toPx()),
        blendMode = BlendMode.DstIn,
    )
}

/** The way out on the left and the rest on the right, or under each other where they do not fit. */
@Composable
private fun Decision(out: (@Composable () -> Unit)?, main: (@Composable () -> Unit)?) = Layout(
    contents = listOf(out ?: {}, main ?: {}),
    Modifier.fillMaxWidth(),
) { (outs, mains), constraints ->
    val gap = 8.dp.roundToPx()
    val back = 9.dp.roundToPx()
    val width = constraints.maxWidth
    val loose = Constraints(maxWidth = width)
    val wanted = (outs + mains).sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap * (outs.size + mains.size - 1) - if (outs.isEmpty()) 0 else back
    if (wanted <= width) {
        val left = outs.map { it.measure(loose) }
        val right = mains.map { it.measure(loose) }
        val height = (left + right).maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = -back
            for (one in left) {
                one.placeRelative(x, (height - one.height) / 2)
                x += one.width + gap
            }
            x = width - right.sumOf { it.width } - gap * (right.size - 1)
            for (one in right) {
                one.placeRelative(x, (height - one.height) / 2)
                x += one.width + gap
            }
        }
    } else {
        val above = mains.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
        val below = outs.map { it.measure(loose) }
        val all = above + below
        layout(width, all.sumOf { it.height } + gap * (all.size - 1)) {
            var y = 0
            for (one in all) {
                one.placeRelative(if (one in below) -back else 0, y)
                y += one.height + gap
            }
        }
    }
}

/** Words in a ticket, under its title (`.tk-say`). */
@Composable
fun TicketText(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(top = 10.dp))

/**
 * A question with two answers: the action and the way out. The action is sent once for a press, and
 * an error is said above the two. [calm] is for stopping, deleting, removing, archiving or discarding.
 */
@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    action: String,
    onClose: () -> Unit,
    calm: Boolean = false,
    out: String = "Go back",
    work: Work = rememberWork(),
    onConfirm: suspend () -> Unit,
) = Sheet(
    title, onClose, tone = if (calm) SheetTone.CALM else SheetTone.NORMAL, busy = work.busy, error = work.error,
    out = { PlainButton(out, enabled = !work.busy, onClick = onClose) },
    main = {
        val press = { work.run(onConfirm) }
        if (calm) OutlineButton(action, enabled = !work.busy, onClick = press) else MainButton(action, enabled = !work.busy, onClick = press)
    },
) { TicketText(body) }
