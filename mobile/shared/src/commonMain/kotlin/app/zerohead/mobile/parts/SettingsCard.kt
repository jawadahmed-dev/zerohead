package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
) = Card(modifier) {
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
