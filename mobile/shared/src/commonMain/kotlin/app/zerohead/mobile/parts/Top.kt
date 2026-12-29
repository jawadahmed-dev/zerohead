package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh

/**
 * A screen's sentence and what can be done here (`.top`): at its right in a window with room for
 * both, and under it on a phone, [gap] lower.
 */
@Composable
fun Top(title: AnnotatedString, sub: String? = null, modifier: Modifier = Modifier, gap: Dp = 16.dp, acts: @Composable () -> Unit) {
    if (!Zh.desk) return Say(title, sub, modifier) { Actions(Modifier.padding(top = gap)) { acts() } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth < 600.dp) Column {
            Say(title, sub)
            Actions(Modifier.padding(top = 14.dp)) { acts() }
        } else Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Say(title, sub, Modifier.weight(1f))
            Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(6.dp)) { acts() }
        }
    }
}

@Composable
fun Top(title: String, sub: String? = null, modifier: Modifier = Modifier, gap: Dp = 16.dp, acts: @Composable () -> Unit) = Top(AnnotatedString(title), sub, modifier, gap, acts)
