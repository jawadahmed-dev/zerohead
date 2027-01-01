package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.theme.Zh

/** The words of a setting that an older computer keeps to itself. */
const val ON_THE_COMPUTER = "Do this on the computer itself."

/** One card of Settings: its icon and name, what is in it, and the buttons that belong to its head. */
@Composable
fun SettingsCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** At the right of the name, or under it where there is no room. */
    head: (@Composable () -> Unit)? = null,
    /** The last line, with its buttons. */
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inside: @Composable ColumnScope.() -> Unit = {
        Beside {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, size = 16.dp, color = Zh.colors.textMuted)
                Text(title, Modifier.semantics { heading() }, Zh.type.cardTitle)
            }
            head?.invoke()
        }
        content()
        if (actions != null) Actions { actions() }
    }
    // In a window it has no line around it, as the panels of single lines have none.
    if (Zh.desk) Column(modifier.fillMaxWidth().clip(CardShape).background(Zh.colors.raised).padding(18.dp), Arrangement.spacedBy(12.dp), content = inside)
    else Card(modifier, content = inside)
}

/** A setting's name with what it is now, and beside it the button that changes it. */
@Composable
fun SettingRow(title: String, value: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) = Beside(modifier) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        val style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp)
        Text(title, style = style)
        Text(value, style = style, color = Zh.colors.textSecondary)
    }
    action?.invoke()
}

/** Two things at the two ends of a line, or under each other where they do not fit. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Beside(modifier: Modifier = Modifier, content: @Composable () -> Unit) = androidx.compose.foundation.layout.FlowRow(
    modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) { content() }

/** Cards that belong together, under a name (`.settings-group`). */
@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
        if (title != null) Text(title, Modifier.semantics { heading() }, Zh.type.small.copy(fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(500)), Zh.colors.textMuted)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }

/** Settings as lines in one panel (`.settings-lines`). */
@Composable
fun SettingLines(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(CardShape).background(Zh.colors.raised).padding(16.dp), Arrangement.spacedBy(16.dp), content = content)

/** One setting: what it is, what it does in a sentence, and under them its value with the button that changes it. */
@Composable
fun SettingLine(title: String, hint: String?, value: String, action: (@Composable () -> Unit)? = null, more: (@Composable ColumnScope.() -> Unit)? = null) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text(title, Modifier.semantics { heading() }, Zh.type.strong)
            if (hint != null) Note(hint, color = Zh.colors.textSecondary)
        }
        Beside {
            Text(value, style = Zh.type.button, color = Zh.colors.textSecondary)
            action?.invoke()
        }
        more?.invoke(this)
    }
