package app.zerohead.mobile.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Zh

/** Something is on its way (`LoadingState`). */
@Composable
fun Loading(label: String = "Loading…", modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    Alignment.CenterVertically,
) {
    Spinner()
    Text(label, Modifier.weight(1f, fill = false), Zh.type.body.copy(fontSize = 14.sp), Zh.colors.textMuted)
}

@Composable
private fun Dashed(icon: ImageVector?, title: String, text: String, action: (@Composable () -> Unit)?) {
    val colors = Zh.colors
    Column(
        Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(12.dp)).drawBehind {
            val wide = 1.dp.toPx()
            drawRoundRect(
                colors.fieldLine, cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(wide, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * wide, 3 * wide))),
            )
        }.padding(horizontal = 20.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(Modifier.padding(bottom = 12.dp).size(40.dp).background(colors.hover, CircleShape), Alignment.Center) { Icon(icon, size = 20.dp, color = colors.textMuted) }
        }
        Text(title, Modifier.semantics { heading() }, Zh.type.field.copy(fontWeight = FontWeight(600)), align = TextAlign.Center)
        Text(text, Modifier.padding(top = 4.dp), Zh.type.body.copy(fontSize = 14.sp), colors.textMuted, TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 16.dp)) { action() }
    }
}

/** There is nothing here, and what to do about it. */
@Composable
fun Empty(title: String, text: String, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) = Dashed(icon, title, text, action)

/** Never loaded, and there is no connection to load it with. */
@Composable
fun Offline(resource: String, onReconnect: () -> Unit) = Dashed(
    Lucide.WifiOff, "Offline — cannot load $resource", "Reconnect to the zerohead server to fetch the latest $resource.",
) { Button("Reconnect", icon = Lucide.RefreshCw, onClick = onReconnect) }

/** It did not work, why, and the way to try again. Read out as soon as it appears. */
@Composable
fun Failed(message: String, title: String = "Something went wrong", modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    val colors = Zh.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.fillMaxWidth().background(colors.current, shape).border(1.dp, colors.text.copy(alpha = 0.35f), shape).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        Arrangement.spacedBy(10.dp),
    ) {
        Icon(Lucide.AlertCircle, Modifier.padding(top = 2.dp), 16.dp, colors.text)
        Column(Modifier.weight(1f)) {
            Text(title, style = Zh.type.body.copy(fontSize = 14.sp, fontWeight = FontWeight(500)))
            Text(message, style = Zh.type.body.copy(fontSize = 14.sp), color = colors.textSecondary)
            if (onRetry != null) Button("Try again", Modifier.padding(top = 12.dp), icon = Lucide.RefreshCw, onClick = onRetry)
        }
    }
}

enum class AlertTone { ERROR, SUCCESS, WARNING }

/** A few words in a box, beside what they are about (`InlineAlert`). */
@Composable
fun Alert(text: String, modifier: Modifier = Modifier, tone: AlertTone = AlertTone.ERROR) {
    val colors = Zh.colors
    val (line, ink) = when (tone) {
        AlertTone.ERROR -> colors.text.copy(alpha = 0.35f) to colors.text
        AlertTone.SUCCESS -> colors.textSecondary.copy(alpha = 0.35f) to colors.textSecondary
        AlertTone.WARNING -> colors.fieldLine to colors.text
    }
    Text(
        text,
        modifier.fillMaxWidth().background(if (tone == AlertTone.WARNING) colors.hover else colors.current, CardShape).border(1.dp, line, CardShape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { liveRegion = if (tone == AlertTone.ERROR) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        Zh.type.small.copy(fontSize = 12.5.sp), ink,
    )
}

/** What is wrong, in a line without a box. Nothing when there is nothing. */
@Composable
fun Trouble(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    Text(text, modifier.semantics { liveRegion = LiveRegionMode.Assertive }, Zh.type.small, Zh.colors.text)
}

/** Something asked for by its ID that is not there (`LoadProblem`). */
@Composable
private fun NotThere(gone: Boolean, what: String) {
    val modifier = Modifier.padding(vertical = 12.dp)
    if (gone) Failed("It was deleted, or it is in another company.", "This $what is gone.", modifier)
    else Failed("The address is not right. Open it from its list instead.", "There is no $what here.", modifier)
}

/**
 * What stands in a list before there is something: that it loads, or why it does not. With [what],
 * such as "task", one thing asked for by its ID: when it is gone it says so, and there is nothing to try again.
 */
fun <T : Any> LazyListScope.live(live: Live<T>, label: String = "Loading…", what: String? = null, content: LazyListScope.(T) -> Unit) {
    val value = live.value
    val error = live.error
    if (what != null && value == null && live.code in listOf("not_found", "invalid")) item { NotThere(live.code == "not_found", what) }
    else if (error != null) item { Failed(error, if (value == null) "Something went wrong" else "This may be out of date", Modifier.padding(vertical = 12.dp), live::refresh) }
    if (value != null) content(value) else if (error == null) item { Loading(label) }
}

@Composable
fun <T : Any> Loaded(live: Live<T>, label: String = "Loading…", content: @Composable (T) -> Unit) {
    val value = live.value
    val error = live.error
    if (error != null) Failed(error, if (value == null) "Something went wrong" else "This may be out of date", onRetry = live::refresh)
    if (value != null) content(value) else if (error == null) Loading(label)
}
