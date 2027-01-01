package app.zerohead.mobile.screens.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.MediaChanges
import app.zerohead.mobile.data.MediaFilter
import app.zerohead.mobile.data.ProjectChanges
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.media
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.views
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.FeedDay
import app.zerohead.mobile.lib.NEEDS_SHOWN
import app.zerohead.mobile.lib.Need
import app.zerohead.mobile.lib.Planned
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.agentId
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.feedDays
import app.zerohead.mobile.lib.holdSentence
import app.zerohead.mobile.lib.homeSentence
import app.zerohead.mobile.lib.plainLine
import app.zerohead.mobile.lib.planned
import app.zerohead.mobile.lib.scheduleWords
import app.zerohead.mobile.lib.weekdayOf
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.fell
import app.zerohead.mobile.model.toRead
import app.zerohead.mobile.parts.NeedShape
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.bend
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.mountains
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.trail
import app.zerohead.mobile.platform.thumbnail
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.grain
import app.zerohead.mobile.screens.approvals.ApproveSheet
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.ViewRoute
import app.zerohead.mobile.data.forGallery
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.LocalBarRoom
import app.zerohead.mobile.shell.LocalTopCover
import app.zerohead.mobile.shell.LocalTopRoom
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Colors
import app.zerohead.mobile.lib.cleanInboxWords
import app.zerohead.mobile.lib.asSentence
import app.zerohead.mobile.desktop.nowShowing
import app.zerohead.mobile.desktop.LocalBackdrop
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.BACKDROP
import app.zerohead.mobile.desktop.TOP_ROW
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.imageResource

/** The path runs here, and faces stand on it. */
private val Gutter: Dp @Composable get() = if (largeLetters) 56.dp else 76.dp
private val TrailX: Dp @Composable get() = Gutter / 2

/** The owner set letters so large that a word needs most of the width. */
internal val largeLetters: Boolean @Composable get() = LocalDensity.current.fontScale > 1.3f

/** Rows that are there before **Show older days**, in whole days. */
private const val FIRST_ROWS = 10
private const val AT_WORK = 5
private const val MOST_RUNS = 500

/**
 * Today: one path through the days. It comes down from the mountains with what is planned,
 * passes what needs the owner and who is at work now, and goes on through what was done, day by day.
 */
@Composable
fun HomeScreen(here: Here) {
    val all = here.all
    val now = all.now
    val result = all.result
    val updates = rememberLive(here.computer, "updates", InstallChanges::updates) { here.computer.install.updates() }
    val views = rememberLive(here.computer, here.key("views"), { false }) { here.api.views.list() }
    val routines = rememberLive(here.computer, here.key("routines"), ProjectChanges::routines) { here.api.projects.routines() }
    val pictures = rememberLive(here.computer, here.key("feed/pictures"), MediaChanges::list) { here.api.media.list(MediaFilter("image", "", "", "", null)) }
    val made = rememberLive(here.computer, here.key("feed/made"), MediaChanges::list, ask = Zh.desk) { here.api.media.list(MediaFilter("all", "", "", "", null)) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var ahead by rememberSaveable { mutableStateOf(false) }
    var moreDays by rememberSaveable { mutableIntStateOf(0) }
    var limit by rememberSaveable { mutableIntStateOf(0) }
    val older = rememberLive(here.computer, here.key("runs/feed/$limit"), RunChanges::list, ask = limit > 0) { here.api.runs.list(limit = limit) }
    // What the owner's last decision here did, said until he leaves Today.
    var decided by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<HomeSheet?>(null) }

    val carded = result?.needs.orEmpty().mapNotNull { need -> (need as? Need.FailedRun)?.run?.id ?: (need as? Need.ToApprove)?.approval?.runId }.toSet()
    val runs = older.value ?: all.runs.value.orEmpty()
    val days = remember(runs, all.runs.value, carded, all.tasks.value, now / 60_000) {
        feedDays((all.runs.value.orEmpty() + runs).distinctBy { it.id }, carded, all::task, now)
    }
    val first = remember(days) { var rows = 0; days.takeWhile { day -> (rows < FIRST_ROWS).also { rows += day.runs.size } }.size }
    val shown = days.take(first + moreDays)
    val plans = remember(routines.value, now / 60_000) { planned(routines.value.orEmpty(), now) }
    val today = plans.filter { it.today }
    val after = plans.filterNot { it.today }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val room = LocalTopRoom.current
    val bar = LocalBarRoom.current
    val desk = Zh.desk
    val sun = result?.needs.orEmpty().isNotEmpty()
    if (!desk) Follow(list, shown)
    else {
        val backdrop = LocalBackdrop.current
        SideEffect { backdrop.sun = sun }
        DisposableEffect(backdrop, list) {
            backdrop.list = list
            onDispose { if (backdrop.list == list) backdrop.list = null }
        }
    }
    // What is open beside the path, in a window.
    val showing = if (desk) here.nowShowing() else null
    OverTheBar(if (desk) bar else 0.dp) { BoxWithConstraints(Modifier.fillMaxSize()) {
        val start = if (desk) 22.dp else 0.dp
        // With room for both, what was made stands between the path and what is open at the right.
        val wide = desk && maxWidth >= 1180.dp
        val beside = wide || desk && maxWidth >= 860.dp && result?.running.orEmpty().isNotEmpty()
        val rail = if (wide) minOf(720.dp, maxWidth - start - 620.dp) else minOf(320.dp, maxWidth * 0.32f)
        val path = if (wide) minOf(860.dp, maxWidth - start - rail - 70.dp) else 780.dp
        val end = if (!desk) 0.dp else if (beside) maxOf(rail + 64.dp, maxWidth - start - path) else maxOf(8.dp, maxWidth - start - path)
        if (result != null) Onward(list, start)
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = start, end = end, bottom = bar + 20.dp)) {
            item(HEAD) { if (desk) DeskHead(weekdayOf(now), end) else Head(weekdayOf(now), room, sun) }
            if (after.isNotEmpty()) {
                if (ahead) for (plan in after) item("plan/${plan.routine.id}") { PlannedRow(here, plan) }
                item("ahead") {
                    Step(dotted = true) {
                        PlainButton(
                            if (ahead) "Only today" else "After today, ${after.size} planned", icon = if (ahead) Lucide.ChevronDown else Lucide.ChevronRight,
                        ) { ahead = !ahead }
                    }
                }
            }
            for (plan in today) item("plan/${plan.routine.id}") { PlannedRow(here, plan) }

            item(NOW) {
                val sentence = result?.let { homeSentence(it, all::nameOf, now) }
                val needs = result?.needs?.size ?: 0
                Step(turn = true, node = { NowMark(needs) }) {
                    Column(Modifier.padding(top = 7.dp, bottom = 10.dp, end = 4.dp)) {
                        Text(sentence?.let { it.before + it.underlined + it.after } ?: "One moment.", Modifier.semantics { heading() }, Zh.type.slip)
                        @Composable
                        fun line(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(top = 3.dp), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp), Zh.colors.textSecondary)
                        line(
                            when {
                                sentence == null -> "Looking at what your agents are doing."
                                all.agentList.isEmpty() -> "You have no agents yet. Add one, then give it a task in its chat."
                                else -> sentence.sub
                            },
                        )
                        if (sentence != null && all.agentList.isEmpty()) TextLink("New agent", style = Zh.type.button) { here.go(NewAgentRoute) }
                        for (said in listOfNotNull(holdSentence(updates.value), decided)) line(said, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (all.failed) {
                            line("Part of this could not be loaded, so it may be incomplete.")
                            TextLink("Try again", style = Zh.type.button, onClick = all::retry)
                        }
                    }
                }
            }
            updates.value?.takeIf { it.whatsNewUnseen && it.installedNotes.isNotEmpty() }?.let { status -> item("new") { Step(swing = 0f) { WhatsNew(here, status) } } }
            if (result == null) return@LazyColumn

            val needs = if (showAll) result.needs else result.needs.take(NEEDS_SHOWN)
            needs.forEachIndexed { at, need ->
                item("need/${need.key}") {
                    Step(moving(), at, { NeedFace(here, need) }) {
                        Box(
                            Modifier.padding(bottom = 14.dp).fillMaxWidth().background(Zh.colors.raised, NeedShape)
                                .then(if (showing != null && need.opens(here) == showing) Modifier.border(2.dp, Zh.colors.text, NeedShape) else Modifier).padding(if (desk) 18.dp else 14.dp),
                        ) { if (need.opens(here) != null && need.opens(here) == showing) OpenNeed(here, need) else NeedCard(here, need, at == 0 && showing == null) { sheet = it } }
                    }
                }
            }
            if (result.needs.size > NEEDS_SHOWN) item("needs/all") {
                Step { PlainButton(if (showAll) "Show fewer" else "Show all ${result.needs.size}", Modifier.padding(bottom = 6.dp)) { showAll = !showAll } }
            }
            if (!beside) result.running.take(AT_WORK).forEachIndexed { at, run -> item("run/${run.id}") { Step(moving(), at) { RunningRow(here, run) } } }
            if (!beside && result.running.size > AT_WORK) item("run/more") {
                Step { PlainButton("And ${result.running.size - AT_WORK} more") { here.sections.open(Section.TEAM) } }
            }
            val toRead = all.inbox.value?.items.orEmpty().count { it.toRead }
            if (toRead > 0) item("read") {
                Step { TextLink("$toRead ${if (toRead == 1) "update" else "updates"} to read", style = Zh.type.button) { here.sections.open(Section.INBOX) } }
            }

            if (result.needs.isEmpty() && result.running.isEmpty() && days.none { it.title == EARLIER }) item("day/none") {
                DayName(EARLIER)
                Step { Note("Nothing has finished today.", Modifier.padding(bottom = 10.dp)) }
            }
            for (day in shown) {
                item("day/${day.date}") { DayName(day.title) }
                day.runs.forEachIndexed { at, run -> item("done/${run.id}") { Step(moving(), at) { DoneRow(here, run, day.title == EARLIER, picturesOf(run, pictures.value?.items.orEmpty())) } } }
            }
            // Further back there is the list of all runs.
            val asked = maxOf(limit, 100)
            val whole = (all.runs.value?.size ?: 0) < 100 || older.value?.let { it.size < limit } == true || limit >= MOST_RUNS
            if (shown.size < days.size || !whole) item("older") {
                Step {
                    PlainButton(if (older.value == null && limit > 0 && older.error == null) "Loading…" else "Show older days", icon = Lucide.ChevronDown) {
                        if (shown.size >= days.size) limit = minOf(asked + 200, MOST_RUNS)
                        moreDays += 3
                    }
                }
            } else if (limit >= MOST_RUNS) item("runs") { Step { TextLink("See all runs", style = Zh.type.button) { here.sections.open(Section.RUNS) } } }
            views.value?.takeIf { it.isNotEmpty() }?.let { saved ->
                item("views") {
                    DayName("Views")
                    Step { for (view in saved) TextLink(view.title, style = Zh.type.button) { here.go(ViewRoute(view.id)) } }
                }
            }
        }
        if (beside && !wide) AtWork(here, list, result!!.running, rail, 30.dp)
        if (wide && result != null) Glance(list, start + path + 56.dp, rail, bar) {
            if (result.running.isNotEmpty()) Column(Modifier.padding(bottom = 26.dp)) { RunningNow(here, result.running) }
            MadeLately(here, made.value?.items.orEmpty(), if (rail >= 620.dp) 3 else 2, made::refresh)
            SevenDays(here, Modifier.padding(top = 18.dp))
        }
        if (desk) Bar(list)
        val before = 1 + (if (after.isNotEmpty()) 1 + (if (ahead) after.size else 0) else 0) + today.size
        val away by remember(before) { derivedStateOf { list.layoutInfo.visibleItemsInfo.let { seen -> seen.isNotEmpty() && seen.none { it.key == NOW } } } }
        if (away) Box(
            Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = bar + 6.dp).background(Zh.colors.action, corner(22.dp))
                .press(shape = corner(22.dp)) {
                    scope.launch { list.animateScrollToItem(before, -with(density) { (room + 90.dp).roundToPx() }) }
                }.heightIn(min = 44.dp).padding(horizontal = 18.dp),
            Alignment.Center,
        ) { Text("Back to now", style = Zh.type.button, color = Zh.colors.actionText) }
    } }

    val close = { sheet = null }
    when (val open = sheet) {
        is HomeSheet.Approve -> ApproveSheet(here, open.approval, onClose = close) {
            decided = it
            close()
        }
        is HomeSheet.Acknowledge -> AcknowledgeSheet(here, open.fault, close)
        is HomeSheet.RaiseBudget -> BudgetSheet(here, open, close)
        null -> Unit
    }
}

/** What gets the keyboard is scrolled to above the bar, which floats over the foot of these lists. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OverTheBar(bar: Dp, content: @Composable () -> Unit) {
    val covered = with(LocalDensity.current) { bar.toPx() }
    val usual = LocalBringIntoViewSpec.current
    val spec = remember(covered, usual) {
        object : BringIntoViewSpec {
            // A small box that scrolls in itself is not under the bar.
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                usual.calculateScrollDistance(offset, size, if (containerSize > covered * 3) containerSize - covered else containerSize)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

private const val HEAD = "head"
private const val NOW = "now"
private const val EARLIER = "Earlier today"

/** The chat, the task or the item in which this is answered too. */
private fun Need.opens(here: Here): String? = when (this) {
    is Need.ToApprove -> approval.taskId?.takeIf { here.all.chatOf(it) != null || here.all.task(it) != null }
    is Need.Asked -> item.taskId?.takeIf { here.all.chatOf(it) != null || here.all.task(it) != null } ?: item.id
    else -> null
}

/** Its buttons are in what is open beside it, so they are not here a second time. */
@Composable
private fun OpenNeed(here: Here, need: Need) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val what = when (need) {
        is Need.ToApprove -> asSentence(need.approval.title)
        is Need.Asked -> cleanInboxWords(need.item.title, here.all.agentList.associate { it.id to it.name }, fallback = true)
        else -> ""
    }
    Text(what, style = Zh.type.slip)
    Note("Open on the right")
}

/** What was answered moves down the path, and what comes takes its place. */
@Composable
private fun LazyItemScope.moving(): Modifier = if (Zh.still) Modifier else Modifier.animateItem()

/** Tells the row at the top whether the landscape is under it, and else which day is read. */
@Composable
private fun Follow(list: LazyListState, days: List<FeedDay>) {
    val cover = LocalTopCover.current
    LaunchedEffect(list, days) {
        snapshotFlow { list.firstVisibleItemIndex to (list.firstVisibleItemScrollOffset > 8) }.collect { (at, moved) ->
            cover.clear = at == 0 && !moved
            val key = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }?.key as? String
            val day = when {
                key?.startsWith("day/") == true -> days.firstOrNull { "day/${it.date}" == key }
                key?.startsWith("done/") == true -> days.firstOrNull { one -> one.runs.any { "done/${it.id}" == key } }
                else -> null
            }
            cover.day = day?.title
        }
    }
}

/** One piece of the path. [at] lets it swing from side to side, and a [node] stands on it. */
@Composable
private fun Step(
    modifier: Modifier = Modifier,
    at: Int = 0,
    node: (@Composable BoxScope.() -> Unit)? = null,
    dotted: Boolean = false,
    /** Above it the path is only planned. */
    turn: Boolean = false,
    swing: Float = if (at % 2 == 0) 1f else -1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val color = Zh.colors.fieldLine
    val trailX = TrailX
    Row(
        modifier.fillMaxWidth().drawBehind {
            val x = trailX.toPx()
            val by = swing * 8.dp.toPx()
            val line = Path().apply { bend(x, by, 0f, size.height) }
            if (turn) {
                // They meet behind the mark.
                val mark = NowMiddle.toPx()
                trail(Path().apply { moveTo(x, 0f); lineTo(x, mark) }, color, dotted = true)
                trail(Path().apply { moveTo(x, mark); lineTo(x, size.height) }, color)
            } else trail(line, color, dotted)
        }.padding(end = 14.dp),
    ) {
        Box(Modifier.width(Gutter), Alignment.TopCenter) { node?.invoke(this) }
        Column(Modifier.weight(1f), content = content)
    }
}

/** Under the last row the path goes on to the edge of the phone. */
@Composable
private fun Onward(list: LazyListState, start: Dp) {
    val color = Zh.colors.fieldLine
    val trailX = TrailX
    Canvas(Modifier.fillMaxSize().padding(start = start)) {
        val info = list.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 } ?: return@Canvas
        val each = 84.dp.toPx()
        var top = (last.offset + last.size).toFloat()
        var side = -1f
        val line = Path()
        while (top < size.height) {
            line.bend(trailX.toPx(), side * 8.dp.toPx(), top, top + each)
            top += each
            side = -side
        }
        trail(line, color)
    }
}

/** The mountains, which the sun comes up behind while something needs the owner, and the day's name. */
@Composable
private fun Head(day: String, room: Dp, sun: Boolean) {
    val colors = Zh.colors
    val printed = Zh.look.printed
    val art = imageResource(mountains(Zh.look))
    val noise = imageResource(Res.drawable.grain)
    val grain = remember(noise) { ShaderBrush(ImageShader(noise, TileMode.Repeated, TileMode.Repeated)) }
    val up by animateFloatAsState(if (sun) 0f else 1.5f, if (Zh.still) snap() else tween(1400, easing = Ease), label = "sun")
    val trailX = TrailX
    Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.matchParentSize().clipToBounds()) {
            // The picture is wider than the phone, and its peaks stand on the right.
            mountainScene(size, colors, printed, art, grain, up, wide = maxOf(size.width * 1.06f, 440.dp.toPx()), radius = 31.dp.toPx(), fade = 56.dp.toPx())
            val x = trailX.toPx()
            val end = size.height
            trail(
                Path().apply {
                    moveTo(size.width * 0.47f, end - 26.dp.toPx())
                    cubicTo(size.width * 0.3f, end - 16.dp.toPx(), x, end - 26.dp.toPx(), x, end)
                },
                colors.fieldLine, dotted = true,
            )
        }
        Text(day, Modifier.padding(start = 20.dp, end = 20.dp, top = room + 4.dp, bottom = 88.dp).semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))
    }
}

/** The sky, the sun behind the peaks on the right, [up] from 0 (risen) to 1.5 (set), and the way it fades into the page. */
internal fun DrawScope.mountainScene(size: Size, colors: Colors, printed: Boolean, art: ImageBitmap, grain: Brush, up: Float, wide: Float, radius: Float, fade: Float, aside: Float = 0f) {
    drawRect(if (printed) SolidColor(colors.sky) else Brush.verticalGradient(listOf(lerp(colors.sky, colors.page, 0.78f), colors.sky), 0f, size.height), size = size)
    drawRect(grain, size = size, alpha = 0.55f)
    if (printed) dots(lerp(colors.sky, colors.text, 0.17f), Rect(Offset.Zero, size), 5.dp.toPx(), 0.8.dp.toPx())
    val height = wide * 876 / 1800
    val left = size.width - wide - aside
    // A wide one is cut at its foot and not at its peaks.
    val top = maxOf(size.height - height, -height * 0.1f)
    val middle = Offset(left + wide * 0.7f, top + height * 0.24f + 2 * radius * up)
    if (printed) clipPath(Path().apply { addOval(Rect(middle, radius)) }) { dots(colors.needsDisc, Rect(middle, radius), 4.dp.toPx(), 2.3.dp.toPx()) }
    else {
        drawCircle(Brush.radialGradient(listOf(colors.needsDisc.copy(alpha = 0.34f * (1 - up / 1.5f)), Color.Transparent), middle, radius * 4), radius * 4, middle)
        drawCircle(colors.needsDisc, radius, middle)
    }
    drawImage(art, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(wide.roundToInt(), height.roundToInt()), filterQuality = FilterQuality.Medium)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, colors.page), size.height - fade, size.height - 2.dp.toPx()), Offset(0f, size.height - fade), Size(size.width, fade))
}

private fun DrawScope.dots(color: Color, within: Rect, apart: Float, radius: Float) {
    var y = within.top
    while (y <= within.bottom) {
        var x = within.left
        while (x <= within.right) {
            drawCircle(color, radius, Offset(x, y))
            x += apart
        }
        y += apart
    }
}

/** The same in a window, where the landscape lies under everything (`Landscape`): the name, and the path that comes from the peaks. */
@Composable
private fun DeskHead(day: String, end: Dp) {
    val color = Zh.colors.fieldLine
    val trailX = TrailX
    Box(
        Modifier.fillMaxWidth().height(BACKDROP - TOP_ROW).drawBehind {
            val x = trailX.toPx()
            val right = size.width + end.toPx()
            val y = size.height - 22.dp.toPx()
            trail(
                Path().apply {
                    moveTo(maxOf(right - 360.dp.toPx(), size.width * 0.6f), y)
                    cubicTo(right * 0.4f, y + 12.dp.toPx(), x, y - 14.dp.toPx(), x, size.height)
                },
                color, dotted = true,
            )
        },
    ) { Text(day, Modifier.padding(start = 18.dp, top = 14.dp).semantics { heading() }, Zh.type.say.copy(fontSize = 38.sp)) }
}

/** Beside the path where there is room: it goes along with "now", and stays in view further down. */
@Composable
private fun BoxScope.AtWork(here: Here, list: LazyListState, runs: List<Run>, width: Dp, end: Dp) = Column(
    Modifier.align(Alignment.TopEnd).offset {
        val now = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == NOW }?.offset
        IntOffset(0, maxOf(now ?: if (list.firstVisibleItemIndex == 0) (BACKDROP - TOP_ROW).roundToPx() else 0, 24.dp.roundToPx()))
    }.padding(end = end).width(width),
) {
    RunningNow(here, runs)
}

@Composable
private fun RunningNow(here: Here, runs: List<Run>) {
    Text("At work", Modifier.padding(start = 4.dp, top = 9.dp, bottom = 6.dp).semantics { heading() }, Zh.type.label)
    for (run in runs.take(AT_WORK)) RunningRow(here, run)
    if (runs.size > AT_WORK) PlainButton("And ${runs.size - AT_WORK} more") { here.sections.open(Section.RUNS) }
}

/** The column between the path and what is open. It begins under the landscape, goes up with it, and is read by itself. */
@Composable
private fun Glance(list: LazyListState, from: Dp, width: Dp, bar: Dp, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    val under = BACKDROP - TOP_ROW + 8.dp
    val top by remember(list, density) { derivedStateOf { if (list.firstVisibleItemIndex > 0) 16.dp else maxOf(16.dp, under - with(density) { list.firstVisibleItemScrollOffset.toDp() }) } }
    Column(Modifier.padding(start = from, top = top).width(width).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = bar + 20.dp), content = content)
}

/** Where the middle of the mark is, from the top of its row. */
private val NowMiddle = 25.dp

/** The sun on the path with the number of things, or a quiet ring. The sentence beside it says the same. */
@Composable
private fun NowMark(needs: Int) = Box(Modifier.height(NowMiddle * 2), Alignment.Center) {
    if (needs > 0) Box(Modifier.size(36.dp).background(Zh.colors.needsDisc, CircleShape), Alignment.Center) {
        Text(if (needs > 99) "99+" else "$needs", style = Zh.type.body.copy(fontSize = if (needs > 99) 13.sp else 17.sp, lineHeight = 20.sp, fontWeight = FontWeight(700)), color = Zh.colors.needsDiscText)
    } else Box(Modifier.size(20.dp).background(Zh.colors.page, CircleShape).border(3.dp, Zh.colors.text, CircleShape))
}

@Composable
private fun NeedFace(here: Here, need: Need) {
    val who = need.agentId
    if (who == null) return Box(Modifier.padding(top = 20.dp).size(14.dp).background(Zh.colors.needsDisc, CircleShape))
    val name = here.all.nameOf(who)
    val chat = here.all.bots.value?.bots?.firstOrNull { it.agentId == who }?.taskId
    // What it holds goes over the edge, so it stands on the button and not in it.
    Box(Modifier.padding(top = 6.dp).size(if (largeLetters) 52.dp else 60.dp), Alignment.Center) {
        Box(
            Modifier.fillMaxSize().background(Zh.colors.page, CircleShape).press(shape = CircleShape) { if (chat != null) here.openChat(chat, name) else here.go(AgentRoute(who)) }
                .semantics { contentDescription = "Talk to $name" },
        )
        AgentFace(who, name, ring = Ring.YOU, size = if (largeLetters) 33.dp else 42.dp)
    }
}

@Composable
private fun PlannedRow(here: Here, plan: Planned) = Step(dotted = true) {
    val routine = plan.routine
    Row(
        Modifier.fillMaxWidth().press(shape = InputShape) { here.go(RoutineRoute(routine.id)) }.heightIn(min = 52.dp).padding(vertical = 5.dp),
        Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
    ) {
        if (!largeLetters) Time(plan.at)
        AgentFace(routine.agentId, here.all.nameOf(routine.agentId), mood = Mood.IDLE, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(routine.title, style = Zh.type.body.copy(fontWeight = FontWeight(600), lineHeight = 20.sp), maxLines = 2)
            if (largeLetters) Time(plan.at)
            Note("${here.all.nameOf(routine.agentId)}, ${scheduleWords(routine.schedule).replaceFirstChar(Char::lowercase)}")
        }
    }
}

@Composable
private fun Time(text: String) = Text(text, Modifier.widthIn(min = 40.dp), Zh.type.small.copy(lineHeight = 20.sp), Zh.colors.textMuted, maxLines = 1)

@Composable
private fun DayName(title: String) {
    val color = Zh.colors.fieldLine
    Step(Modifier, swing = 0f, node = { Box(Modifier.padding(top = 21.dp).size(13.dp).background(Zh.colors.page, CircleShape).border(2.5.dp, color, CircleShape)) }) {
        Text(title, Modifier.padding(top = 15.dp, bottom = 5.dp).semantics { heading() }, Zh.type.label)
    }
}

/** Work that ended: what it was, by whom and with what, and a few of its pictures. It opens the work. */
@Composable
private fun DoneRow(here: Here, run: Run, today: Boolean, pictures: List<MediaItem>) {
    val all = here.all
    val name = all.nameOf(run.agentId)
    val task = all.task(run.taskId)
    val failed = run.fell
    val how = when (run.status) {
        "failed" -> "failed"
        "cancelled" -> "was stopped"
        "timed_out" -> if (run.continues) "ran out of time, continuing" else "ran out of time"
        else -> null
    }
    val said = if (failed) errorFirst(run.error) else if (how != null) "" else plainLine(run.resultText.orEmpty())
    val time = clockTime(run.finishedAt ?: run.updatedAt, run.finishedAt ?: run.updatedAt)
    Column(Modifier.fillMaxWidth().press(shape = InputShape) { here.openWork(run.id, run.taskId) }.padding(vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(11.dp)) {
            if (!largeLetters) Time(time)
            AgentFace(run.agentId, name, mood = if (failed) Mood.FAILED else Mood.IDLE, size = 30.dp)
            Column(Modifier.weight(1f)) {
                Text(task?.title ?: if (failed) "$name’s run $how" else "$name finished a run", style = Zh.type.body.copy(fontWeight = FontWeight(600), lineHeight = 20.sp), maxLines = 2)
                if (largeLetters) Time(time)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (failed) Icon(Lucide.AlertTriangle, Modifier.padding(top = 2.dp), 14.dp, Zh.colors.textSecondary)
                    Text(
                        listOfNotNull(if (how == null) name else "$name $how", said.ifEmpty { null }).joinToString(": "),
                        style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 19.sp), color = Zh.colors.textSecondary, maxLines = if (today) 3 else 2,
                    )
                }
            }
        }
        if (pictures.isNotEmpty()) Row(Modifier.padding(start = if (largeLetters) 0.dp else 92.dp, top = 8.dp), Arrangement.spacedBy(8.dp)) { for (item in pictures) Thumb(here, item) }
    }
}

/** Made in this run, or for its task where the computer does not say in which. */
private fun picturesOf(run: Run, items: List<MediaItem>): List<MediaItem> =
    items.filter { it.attachment.agentId != null && (it.attachment.runId?.let { id -> id == run.id } ?: (it.attachment.taskId != null && it.attachment.taskId == run.taskId)) }.take(2)

@Composable
private fun Thumb(here: Here, item: MediaItem) {
    val file = item.attachment
    val api = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    var image by remember(file.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(api, file.id) {
        try {
            image = thumbnail(api.attachment(file.forGallery()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Its work has it too, and can try again.
        }
    }
    image?.let { Image(it, file.title, Modifier.height(96.dp).widthIn(max = 104.dp).clip(ControlShape), contentScale = ContentScale.Crop) }
}
