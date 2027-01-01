@file:OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import kotlin.math.roundToInt

/** Where a screen is opened: over the first one of a section, or that one itself. */
internal class Opening(val section: Section, val route: Any? = null, /** What the computer answers here instead. */ val with: Map<String, String> = emptyMap())

/** Something that comes up only after more than one press. [open] does those. */
internal class Shown(val at: Opening, val open: TestPhone.() -> Unit)

/** Not pressed on the walk, because what they open is not the app's. */
private val SYSTEMS_OWN = listOf("Attach files", "Add files", "Save a copy", "Attach media", "Choose a file", "Choose file", "Choose files", "Import file")

private val NUMBER = Regex("\\d+")

/** There only while a conversation is scrolled back, which the walk does to look at it. */
private val ONLY_READING_BACK = setOf("Back to latest", "New messages")

/** Only a way out of a dialog, which Esc tries for each of them. */
private val WAYS_OUT = setOf("Cancel", "Close", "Go back", "Not now", "Done", "Back")

/** Goes once through what is on top with Tab, in a test that brought it up for something else. */
internal fun TestPhone.stops(where: String, desk: Desk) {
    val keyboard = Keyboard(this, desk)
    keyboard.around(where)
    check(keyboard.wrong.isEmpty()) { keyboard.wrong.joinToString("\n") }
}

/**
 * Somebody who has only a keyboard. It opens a screen, goes through it with Tab, presses everything
 * with Enter, and does the same in each dialog and menu that comes up. What is wrong is collected, so
 * that one run says all of it.
 */
internal class Keyboard(private val phone: TestPhone, private val desk: Desk, private val known: Known = Known()) {
    /** What was gone through already, also in another window. It is not done again wherever it comes up. */
    class Known {
        val dialogs = mutableSetOf<String>()
        val focus = mutableSetOf<String>()

        /** What was there only after another thing was pressed, with that. */
        val behind = mutableMapOf<String, String>()
    }

    val wrong = linkedSetOf<String>()

    /** The names of the dialogs and menus that came up. */
    val opened = linkedSetOf<String>()

    /** What was there at first and could not be found again, because something before it changed the screen. */
    val missed = linkedSetOf<String>()
    private val ui get() = phone.ui
    private val here: Here get() = checkNotNull(desk.here)

    private fun layers(): List<SemanticsNode> = ui.onAllNodes(isRoot()).fetchSemanticsNodes()

    private fun SemanticsNode.all(): Sequence<SemanticsNode> = sequence {
        yield(this@all)
        for (child in children) yieldAll(child.all())
    }

    /** A link in a text says nothing by itself, because its paragraph does. */
    private fun SemanticsNode.isLink() = config.any { it.key.name == "LinkTestMarker" }

    private fun name(node: SemanticsNode): String = if (node.isLink()) "a link" else
        (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ").trim()

    /** What can be pressed or written in, and is on the screen. A link among words is reached through its paragraph. */
    private fun SemanticsNode.used(): List<SemanticsNode> = all().filter { node ->
        val config = node.config
        (SemanticsActions.OnClick in config || SemanticsActions.SetText in config) && SemanticsProperties.Disabled !in config &&
            !node.isLink() && node.boundsInWindow.let { it.width > 1 && it.height > 1 }
    }.toList()

    /** The same, also where it was rolled out of what can be seen. */
    private fun SemanticsNode.there(): List<SemanticsNode> = all().filter { node ->
        val config = node.config
        (SemanticsActions.OnClick in config || SemanticsActions.SetText in config) && SemanticsProperties.Disabled !in config && !node.isLink() && node.size.width > 1 && node.size.height > 1
    }.toList()

    private fun send(key: Key, shift: Boolean = false) {
        val root = checkNotNull(layers().last().root)
        phone.main {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) root.sendKeyEvent(KeyEvent(key, type, isShiftPressed = shift))
        }
        ui.waitForIdle()
    }

    private fun focused(layer: SemanticsNode = layers().last()): SemanticsNode? = layer.all().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

    private fun title(layer: SemanticsNode): String = layer.all().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) } ?: "a dialog without a name"

    private fun pixels(place: Rect): IntArray {
        val image = ui.captureToImage()
        // The ring may stand a little outside.
        val left = (place.left - 4).roundToInt().coerceIn(0, image.width - 1)
        val top = (place.top - 4).roundToInt().coerceIn(0, image.height - 1)
        val wide = ((place.right + 4).roundToInt().coerceIn(left + 1, image.width) - left).coerceAtMost(700)
        val high = ((place.bottom + 4).roundToInt().coerceIn(top + 1, image.height) - top).coerceAtMost(200)
        val map = image.toPixelMap(left, top, wide, high)
        return IntArray(wide * high) { map[it % wide, it / wide].value.toLong().hashCode() }
    }

    /** What belongs to the screen, and not to what is beside every one of them. */
    private var mine: (SemanticsNode) -> Boolean = { true }
    private fun inside(node: SemanticsNode) = layers().size > 1 || mine(node)

    /** The names of all that is on top, also further down. It is at its start afterwards. */
    private fun everything(): Set<String> {
        val all = linkedSetOf<String>()
        val _ = rolled<Unit> {
            layers().last().there().filter(::inside).mapTo(all, ::name)
            null
        }
        for (list in layers().last().all().filter { SemanticsActions.ScrollToIndex in it.config && inside(it) }.toList()) phone.main { val _ = runCatching { list.config[SemanticsActions.ScrollToIndex].action?.invoke(0) } }
        ui.waitForIdle()
        return all
    }

    /** Tab through all of the top layer, once around. Gives the names of all that is in it. */
    fun around(where: String): Set<String> {
        ui.waitForIdle()
        val all = everything()
        val used = layers().last().used().filter(::inside)
        for (node in used) if (name(node).isEmpty()) wrong += "$where: something to press at ${node.boundsInWindow} has no name"
        val seen = linkedMapOf<Int, String>()
        val mineSeen = mutableSetOf<Int>()
        var last: Pair<SemanticsNode, IntArray>? = null
        var unseen = 0
        var steps = 0
        while (steps++ < 400) {
            send(Key.Tab)
            val layer = layers().last()
            val node = focused(layer)
            last?.let { (before, with) ->
                val now = layer.all().firstOrNull { it.id == before.id }
                if (now != null && node?.id != before.id && now.boundsInWindow == before.boundsInWindow && pixels(before.boundsInWindow).contentEquals(with)) {
                    wrong += "$where: nobody sees that “${name(before)}” has the focus"
                }
            }
            last = null
            if (node == null) {
                val hidden = ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().last().all().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }
                wrong += "$where: Tab goes to where nothing shows the focus, ${hidden?.let { "${it.boundsInWindow} in “${it.parent?.let(::name)}”" } ?: "after “${seen.values.lastOrNull()}”"}"
                if (++unseen > 12) break
                continue
            }
            if (node.id in seen) {
                if (seen.size > 1 && seen.keys.last() == node.id) wrong += "$where: Tab stays on “${name(node)}”"
                break
            }
            seen[node.id] = name(node)
            if (inside(node)) mineSeen += node.id
            // A frame keeps it while nothing inside can be used yet.
            if (name(node).isEmpty() && used.isNotEmpty()) wrong += "$where: Tab stops at something without a name, ${node.boundsInWindow}"
            if (known.focus.add("${name(node)} ${node.boundsInWindow.size}")) last = node to pixels(node.boundsInWindow)
        }
        if (steps >= 400) wrong += "$where: Tab does not come around"
        val names = seen.values.toSet()
        val there = layers().last().all().map { it.id }.toSet()
        for (node in used) if (node.id in there && node.id !in seen && name(node) !in names && !(name(node) == "Close" && names.any { it in WAYS_OUT })) wrong += "$where: Tab never reaches “${name(node)}”"
        val plain = names.map { it.replace(NUMBER, "") }.toSet()
        for (name in all) if (name.isNotEmpty() && name !in ONLY_READING_BACK && name.replace(NUMBER, "") !in plain && used.none { name(it) == name }) wrong += "$where: Tab never reaches “$name”, further down"
        return all + seen.filterKeys { it in mineSeen }.values - "a link"
    }

    private fun place() = "${here.sections.now} ${here.nav.currentBackStackEntry?.destination?.route} ${here.nav.currentBackStackEntry?.id} ${here.over?.talk?.id}"

    fun open(opening: Opening) {
        val route = opening.route
        if (route == null) {
            phone.main { here.sections.open(opening.section) }
            // Each section has a way back of its own, which is there only now.
            ui.waitForIdle()
        }
        phone.main {
            if (route == null) {
                here.nav.popBackStack(opening.section.first, inclusive = false)
                here.over?.talk = null
            }
            else if (here.over?.takes(route) == true) here.go(route)
            else here.sections.start(opening.section, route)
        }
        ui.waitForIdle()
    }

    private fun find(name: String, nth: Int = 0): SemanticsNode? = layers().last().used().filter { name(it) == name && inside(it) }.getOrNull(nth)

    /** Rolls every list on top from its start to its end, until [look] gives something. */
    private fun <T : Any> rolled(look: () -> T?): T? {
        look()?.let { return it }
        for (list in layers().last().all().filter { SemanticsActions.ScrollToIndex in it.config && inside(it) }.toList()) for (at in 0..400) {
            var there = false
            phone.main { there = runCatching { list.config[SemanticsActions.ScrollToIndex].action?.invoke(at) == true }.getOrDefault(false) }
            if (!there) break
            ui.waitForIdle()
            look()?.let { return it }
        }
        return null
    }

    /** The same also further down: in a list only what is near is there at all. */
    private fun reach(name: String): SemanticsNode? {
        fun look(same: (String) -> Boolean) = rolled { layers().last().there().firstOrNull { same(name(it)) && inside(it) } }
        val plain = name.replace(NUMBER, "")
        // "1 min ago" may be "2 min ago" by now.
        return find(name) ?: look { it == name } ?: if (plain == name) null else look { it.replace(NUMBER, "") == plain }
    }

    /** Presses what [name] was folded in. */
    private fun unfold(where: String, name: String, tried: Set<String> = emptySet()): SemanticsNode? {
        val around = known.behind[where + name]?.takeIf { it !in tried } ?: return null
        val fold = reach(around) ?: unfold(where, around, tried + name) ?: return null
        if (take(fold)) send(Key.Enter)
        return reach(name)
    }

    private fun take(node: SemanticsNode): Boolean {
        var taken = false
        phone.main { taken = node.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true }
        ui.waitForIdle()
        return taken
    }

    /** What was pressed last, for who looks for the reason. */
    private val trail = ArrayDeque<String>()

    private fun esc() {
        fun top() = layers().let { all -> all.size to all.last().used().map(::name) }
        val before = top()
        phone.escape()
        ui.waitForIdle()
        if (top() != before) return
        // Some dialogs do not close in their first second, so that a second press does no harm.
        ui.mainClock.advanceTimeBy(1_100)
        phone.escape()
        ui.waitForIdle()
    }

    /** Esc until only [floor] layers are left. One that never closes ends the test and is named. */
    private fun escTo(floor: Int) {
        var tries = 0
        while (layers().size > floor) {
            check(tries++ < 12) { "“${title(layers().last())}” does not close with Esc. Pressed last: $trail. In it: ${layers().last().there().map(::name)}" }
            esc()
        }
    }

    /** Presses each of [names] with Enter. [back] makes the screen what it was. */
    private fun press(where: String, names: Iterable<String>, deep: Int = 0, direct: Boolean = false, back: () -> Unit) {
        val floor = layers().size
        val todo = ArrayDeque(names.map { it to 0 })
        val met = names.toMutableSet()
        while (todo.isNotEmpty()) {
            val (name, nth) = todo.removeFirst()
            if (name.isEmpty() || SYSTEMS_OWN.any { name.startsWith(it) }) continue
            if (deep > 0 && name in WAYS_OUT) continue
            if (layers().size != floor) back()
            val node = if (nth > 0) find(name, nth) else find(name) ?: run { back(); reach(name) ?: unfold("$where ", name) }
            if (node == null) {
                if (deep == 0 && nth == 0) missed += name
                continue
            }
            // Two cards may have a button that says the same.
            if (deep == 0 && nth < 2 && find(name, nth + 1) != null) todo.addFirst(name to nth + 1)
            if (SemanticsActions.OnClick !in node.config || SemanticsActions.SetText in node.config) continue
            if (!take(node)) {
                wrong += "$where: “$name” does not take the focus"
                continue
            }
            val stood = place()
            val before = title(layers().last())
            val there = layers().last().used().map(::name)
            // What the last one folds out is out of sight, so only a look further down tells.
            val last = layers().last().used().lastOrNull(::inside)?.id == node.id
            trail += name
            if (trail.size > 8) trail.removeFirst()
            send(Key.Enter)
            val now = layers()
            // A menu goes away for the dialog it opens.
            val instead = deep > 0 && now.size == floor && title(now.last()) != before
            if (now.size > floor || instead) {
                val under = if (instead) floor - 1 else floor
                val title = title(now.last())
                opened += title
                val inner = "$where > $title"
                // A menu with the same name may offer something else.
                val new = known.dialogs.add(title + layers().last().used().map(::name))
                val within = if (new) around(inner) else emptySet()
                var byItself = false
                // Dialogs behind a menu, and what a dialog opens itself.
                if (new && deep < 2) {
                    val again = {
                        if (instead || place() != stood) back() else escTo(floor)
                        // A dialog that was left for another screen is there again with that screen, and nothing was pressed for it.
                        byItself = layers().size > floor && title(layers().last()) == title
                        if (!byItself) {
                            val opener = reach(name)
                            if (opener != null && take(opener)) send(Key.Enter)
                        }
                    }
                    press(inner, within, deep + 1, direct, again)
                    if (layers().size <= under || title(layers().last()) != title) again()
                }
                escTo(under + 1)
                if (layers().size == under + 1) {
                    val over = place()
                    val inIt = layers().last().used().map(::name)
                    esc()
                    // Something that was folded out in it goes first.
                    if (layers().size == under + 1 && title(layers().last()) == title && layers().last().used().map(::name) != inIt) esc()
                    // It stood in the place of another one, which is there again.
                    if (instead && layers().size == under + 1 && title(layers().last()) == before) esc()
                    if (layers().size != under) wrong += "$inner: Esc closes ${if (layers().size > under) "nothing" else "more than the top"}"
                    if (place() != over) wrong += "$inner: Esc also leaves the screen under it"
                    val holds = focused()?.let(::name)
                    if (instead) {
                        // Nothing was pressed to open what the walk opened itself.
                        if (holds == null && !(direct && deep == 1)) wrong += "$inner: after Esc nothing has the focus"
                    } else if (!byItself && find(name, nth) != null && holds != name) wrong += "$inner: after Esc the focus is on ${holds?.let { "“$it”" } ?: "nothing"} and not on “$name”. Pressed last: $trail"
                }
            } else if (place() != stood || now.size < floor) back()
            // Something was folded out.
            else if (now.last().used().map(::name) != there || last) for (more in everything()) if (met.add(more)) {
                todo.addFirst(more to 0)
                val _ = known.behind.getOrPut("$where $more") { name }
            }
        }
    }

    /** What is on top now: its stops, and Esc. */
    fun shown(where: String) {
        val before = layers()
        val title = title(before.last())
        if (before.size > 1) opened += title
        around(if (before.size > 1) "$where > $title" else where)
        if (before.size == 1) return
        esc()
        val now = layers()
        if (now.size >= before.size && title(now.last()) == title) wrong += "$where > $title: Esc closes nothing"
        if (now.size < before.size - 1) wrong += "$where > $title: Esc closes more than the top"
    }

    /** One screen: all of it with Tab, then each thing on it with Enter, or [only] these. [but] was pressed before. */
    fun walk(opening: Opening, but: Set<String> = emptySet(), only: Set<String>? = null): Set<String> {
        val where = opening.route?.let { it::class.simpleName } ?: opening.section.label
        val floor = layers().size
        open(opening)
        val over = layers().size > floor
        if (over) opened += title(layers().last())
        mine = { !frames(it) }
        val began = System.currentTimeMillis()
        val names = only ?: (around(where) - but)
        press(where, names, if (over) 1 else 0, over) {
            escTo(floor)
            open(opening)
        }
        escTo(floor)
        println("walked $where: ${names.size} things in ${(System.currentTimeMillis() - began) / 1000} s, ${wrong.size} wrong so far, not found again: $missed")
        return names
    }

    /** In the row at the top of the window, or in the bar at its foot. */
    private fun frames(node: SemanticsNode): Boolean {
        val window = generateSequence(node) { it.parent }.last().size.height
        val y = node.positionInWindow.y
        return y + node.size.height <= TOP_ROW.value + 1 || node.size.width <= 92 && y >= window - dockRoom(window.dp).value + 8
    }

    /** What is around every screen. */
    fun sidebar() {
        open(Opening(Section.TODAY))
        mine = ::frames
        val names = around("Around every screen")
        press("Around every screen", names) { open(Opening(Section.TODAY)) }
    }
}
