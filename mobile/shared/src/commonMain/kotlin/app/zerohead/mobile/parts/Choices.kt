package app.zerohead.mobile.parts

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Zh

/** One thing a list offers. [group] is a heading over it and those after it. */
class Option<out T>(val value: T, val label: String, val note: String? = null, val group: String? = null, val icon: ImageVector? = null)

@Composable
private fun <T> Options(title: String, options: List<Option<T>>, value: T, onValue: (T) -> Unit, end: Boolean, onClose: () -> Unit) =
    Menu(title, onClose, end = end, minWidth = 190.dp, maxWidth = 360.dp) {
        var group: String? = null
        for (option in options) {
            if (option.group != null && option.group != group) MenuLabel(option.group)
            group = option.group
            MenuItem(
                option.label, {
                    onClose()
                    if (option.value != value) onValue(option.value)
                },
                current = option.value == value, check = true, note = option.note, role = Role.RadioButton,
            )
        }
    }

/** A choice in a dialog: its name, a dotted leader, the word and the arrow. The whole line opens it. */
@Composable
fun <T> PickRow(
    label: String,
    options: List<Option<T>>,
    value: T,
    onValue: (T) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val colors = Zh.colors
    val word = options.firstOrNull { it.value == value }?.label.orEmpty()
    Column(modifier.fillMaxWidth().padding(top = 6.dp).alpha(if (enabled) 1f else 0.6f)) {
        Box(
            Modifier.fillMaxWidth().press(Role.DropdownList, enabled, label = "Choose") { open = true }
                .semantics(mergeDescendants = true) { contentDescription = "$label, $word" },
        ) {
            Leader(
                Modifier.fillMaxWidth().heightIn(min = Finger).padding(vertical = 4.dp),
                { Text(label, color = colors.textMuted) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(word, Modifier.weight(1f, fill = false), Zh.type.field, align = TextAlign.End)
                    Icon(Lucide.ChevronDown, size = 15.dp, color = colors.textMuted)
                }
            }
            if (open) Options(label, options, value, onValue, end = true) { open = false }
        }
        if (hint != null) Note(hint, Modifier.padding(top = 3.dp))
    }
}

/** A choice on a page (the web's `<select>`). [label] is said and not drawn. */
@Composable
fun <T> Select(
    label: String,
    options: List<Option<T>>,
    value: T,
    onValue: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** As small as its words (`.dock-target`), and not as wide as the page. */
    compact: Boolean = false,
    /** Drawn in place of the choice's own words, without a line around it (`.dock-who`). */
    shown: (@Composable RowScope.() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val colors = Zh.colors
    val word = options.firstOrNull { it.value == value }?.label.orEmpty()
    val shape = if (compact) ControlShape else CardShape
    Box(modifier.alpha(if (enabled) 1f else 0.6f)) {
        Row(
            (if (compact) Modifier else Modifier.fillMaxWidth())
                .clip(shape).background(if (shown != null) colors.hover else colors.raised).press(Role.DropdownList, enabled, shape) { open = true }
                .then(if (shown != null) Modifier else Modifier.border(1.dp, colors.fieldLine, shape))
                .semantics(mergeDescendants = true) { contentDescription = "$label, $word" }
                .heightIn(min = Finger).padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 6.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            if (shown != null) shown() else Text(word, Modifier.weight(1f, fill = !compact), Zh.type.field, if (compact) colors.textSecondary else colors.text, maxLines = if (compact) 1 else Int.MAX_VALUE)
            Icon(Lucide.ChevronDown, size = 15.dp, color = colors.textMuted)
        }
        if (open) Options(label, options, value, onValue, end = false) { open = false }
    }
}

/** A box with a tick (`.tk-check`). */
@Composable
fun Check(
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    enabled: Boolean = true,
    /** What a screen reader says where the label is only clear beside something else. */
    said: String? = null,
) {
    val colors = Zh.colors
    Column(modifier.alpha(if (enabled) 1f else 0.6f)) {
        Row(
            Modifier.clip(ControlShape).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChecked).then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier).heightIn(min = Finger).padding(vertical = 5.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            val shape = corner(5.dp)
            Box(
                Modifier.size(18.dp).background(if (checked) colors.text else Color.Transparent, shape)
                    .border(1.5.dp, if (checked) colors.text else colors.fieldLine, shape),
                Alignment.Center,
            ) { if (checked) Icon(Lucide.Check, size = 14.dp, color = if (LocalInTicket.current) colors.raised else colors.page) }
            Text(label, Modifier.weight(1f, fill = false))
        }
        if (hint != null) Note(hint, Modifier.padding(start = 28.dp))
    }
}

/** On or off, said beside it (`.line-switch`). It is saved as soon as it is pressed. */
@Composable
fun Switch(label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, note: String? = null, enabled: Boolean = true, strong: Boolean = false) {
    val colors = Zh.colors
    val at by animateDpAsState(if (on) 21.dp else 3.dp, if (Zh.still) snap() else tween(150, easing = Ease), "switch")
    val indicator: @Composable () -> Unit = {
        Box(
            Modifier.width(44.dp).height(26.dp).background(if (on) colors.action else Color.Transparent, CircleShape)
                .border(1.dp, if (on) colors.action else colors.fieldLine, CircleShape),
        ) {
            Box(Modifier.offset(at, 3.dp).size(20.dp).background(if (on) colors.actionText else colors.textMuted, CircleShape))
        }
    }
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f).clip(ControlShape)
            .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .semantics { stateDescription = if (on) "On" else "Off" }.heightIn(min = Finger).padding(vertical = 5.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = if (strong) Zh.type.strong else Zh.type.body)
            if (note != null) Note(note, color = colors.textSecondary)
        }
        indicator()
    }
}

/** One of several, of which exactly one is picked, each on a line. */
@Composable
fun Choice(title: String, note: String?, picked: Boolean, enabled: Boolean = true, onPick: () -> Unit) {
    val colors = Zh.colors
    Column(Modifier.alpha(if (enabled) 1f else 0.6f)) {
        Row(
            Modifier.fillMaxWidth().clip(ControlShape).selectable(picked, enabled = enabled, role = Role.RadioButton, onClick = onPick)
                .heightIn(min = Finger).padding(vertical = 9.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            Box(Modifier.size(18.dp).border(1.5.dp, if (picked) colors.text else colors.fieldLine, CircleShape), Alignment.Center) {
                if (picked) Box(Modifier.size(9.dp).background(colors.text, CircleShape))
            }
            Column(Modifier.weight(1f)) {
                Text(title)
                if (!note.isNullOrBlank()) Note(note, color = colors.textSecondary)
            }
        }
        Hairline()
    }
}

/** A row that moves sideways, and by itself only so far that the one that is on can be read. It never moves the page. */
private class Sideways(val scroll: ScrollState) {
    var chosen by mutableStateOf<IntRange?>(null)
}

@Composable
private fun rememberSideways(): Sideways {
    val sideways = rememberScrollState().let { remember(it) { Sideways(it) } }
    LaunchedEffect(sideways.chosen, sideways.scroll.viewportSize) {
        val chosen = sideways.chosen ?: return@LaunchedEffect
        val seen = sideways.scroll.viewportSize
        if (seen == 0) return@LaunchedEffect
        if (chosen.last > sideways.scroll.value + seen) sideways.scroll.scrollTo(chosen.last - seen)
        else if (chosen.first < sideways.scroll.value) sideways.scroll.scrollTo(chosen.first)
    }
    return sideways
}

private fun Modifier.keepInSight(sideways: Sideways, on: Boolean) = if (!on) this else onPlaced {
    val from = it.positionInParent().x.toInt()
    sideways.chosen = from..from + it.size.width
}

class Filter<out T>(val value: T, val label: String, val count: Int? = null, val needsYou: Boolean = false)

/** The filters over a list (`.filter`), each with how many there are. One line, which moves sideways when it is too long. */
@Composable
fun <T> Filters(filters: List<Filter<T>>, value: T, onValue: (T) -> Unit, modifier: Modifier = Modifier, over: Dp = 18.dp) {
    val sideways = rememberSideways()
    Row(modifier.padding(top = over).horizontalScroll(sideways.scroll).selectableGroup(), Arrangement.spacedBy(4.dp)) {
        for (filter in filters) {
            Chip(filter.label, filter.value == value, Modifier.keepInSight(sideways, filter.value == value), count = filter.count, needsYou = filter.needsYou) { onValue(filter.value) }
        }
    }
}

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, count: Int? = null, needsYou: Boolean = false, role: Role = Role.Tab, onClick: () -> Unit) {
    val colors = Zh.colors
    Box(
        modifier.clip(ControlShape).background(if (on) colors.current else Color.Transparent).selectable(on, role = role, onClick = onClick)
            .widthIn(min = Finger).heightIn(min = Finger),
        Alignment.Center,
    ) {
        Row(Modifier.padding(horizontal = 9.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (icon != null) Icon(icon, size = 15.dp, color = if (on) colors.text else colors.textMuted)
            Text(text, style = Zh.type.button.copy(fontWeight = FontWeight(if (on) 600 else 400)), color = if (on) colors.text else colors.textSecondary)
            if (count != null) Text("$count", style = Zh.type.small.copy(fontSize = 12.5.sp, fontWeight = FontWeight(500)), color = if (needsYou) colors.light else colors.textMuted)
        }
    }
}

/** Two or three choices, one with only an icon named by its note, in one frame with room around the one that is on (`.segmented`). [raised] fills the frame. A [quiet] one stands beside a screen's title. */
@Composable
fun <T> Inset(options: List<Option<T>>, value: T, onValue: (T) -> Unit, modifier: Modifier = Modifier, raised: Boolean = false, quiet: Boolean = false) {
    val colors = Zh.colors
    val wide = if (raised) Modifier.fillMaxWidth() else Modifier
    Row(modifier.then(wide).clip(CardShape).background(if (quiet) colors.current else if (raised) colors.raised else Color.Transparent)
        .then(if (quiet) Modifier else Modifier.border(1.dp, colors.line, CardShape)).padding(3.dp).selectableGroup(), Arrangement.spacedBy(2.dp)) {
        for (option in options) {
            val on = option.value == value
            Row(
                (if (raised) Modifier.weight(1f) else Modifier).clip(ControlShape).background(if (!on) Color.Transparent else if (quiet) colors.raised else colors.current)
                    .selectable(on, role = Role.RadioButton) { if (!on) onValue(option.value) }
                    .semantics { option.note?.let { contentDescription = it } }
                    .widthIn(min = Finger).heightIn(min = Finger).padding(horizontal = 11.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                val ink = if (on) colors.text else colors.textSecondary
                if (option.icon != null) Icon(option.icon, size = 15.dp, color = ink)
                if (option.label.isNotEmpty()) Text(option.label, style = Zh.type.button.copy(fontWeight = FontWeight(if (on) 600 else 400)), color = ink)
            }
        }
    }
}

/** What opens the rest of the filters (`.more-filters`). [on] says that one of them is in use. */
@Composable
fun MoreFilters(open: Boolean, on: Boolean, onOpen: (Boolean) -> Unit) =
    PlainButton(if (on) "More filters (on)" else "More filters", icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { onOpen(!open) }

/** Two or three words beside each other, all as wide as the longest, one of them on (`.view-switch`). */
@Composable
fun <T> Segmented(options: List<Option<T>>, value: T, onValue: (T) -> Unit, modifier: Modifier = Modifier, sides: Dp = 9.dp, filled: Boolean = true, extra: (@Composable (T) -> Unit)? = null) {
    val colors = Zh.colors
    Row(modifier.width(IntrinsicSize.Max).height(IntrinsicSize.Min).clip(CardShape).border(1.dp, colors.line, CardShape).selectableGroup()) {
        options.forEachIndexed { at, option ->
            val on = option.value == value
            if (at > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(colors.line))
            Row(
                Modifier.weight(1f).background(if (on && filled) colors.current else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { if (!on) onValue(option.value) }
                    .semantics { option.note?.let { contentDescription = it } }
                    .heightIn(min = Finger).padding(horizontal = sides, vertical = 6.dp),
                Arrangement.Center,
                Alignment.CenterVertically,
            ) {
                Text(option.label, style = Zh.type.button.copy(fontWeight = FontWeight(if (on) 600 else 400)), color = if (on) colors.text else colors.textMuted)
                extra?.invoke(option.value)
            }
        }
    }
}

/** The parts of a screen as a row that can be moved sideways (`.settings-nav` on a phone). */
@Composable
fun <T> Tabs(tabs: List<Pair<Option<T>, ImageVector?>>, value: T, onValue: (T) -> Unit, modifier: Modifier = Modifier) {
    val colors = Zh.colors
    val sideways = rememberSideways()
    Column(modifier) {
        Row(Modifier.horizontalScroll(sideways.scroll).selectableGroup().padding(bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
            for ((tab, icon) in tabs) {
                val on = tab.value == value
                val ink = if (on) colors.text else colors.textSecondary
                Row(
                    Modifier.keepInSight(sideways, on).clip(ControlShape).background(if (on) colors.current else Color.Transparent)
                        .selectable(on, role = Role.Tab) { onValue(tab.value) }.heightIn(min = Finger).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(9.dp),
                    Alignment.CenterVertically,
                ) {
                    if (icon != null) Icon(icon, color = if (on) ink else colors.textMuted)
                    Text(tab.label, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (on) 600 else 400)), color = ink, softWrap = false)
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Hairline()
    }
}
