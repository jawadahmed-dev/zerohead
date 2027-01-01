package app.zerohead.mobile.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.theme.Zh

/** Words in the bars stay in their row. Everything under them grows as far as the owner set it. */
@Composable
internal fun BarScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)), content = content)
}

/** The top of the app or of a conversation, up to the edge of the phone (`.side`). */
@Composable
fun TopSurface(modifier: Modifier = Modifier, color: Color = Zh.colors.side, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(color).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
    content = content,
)

/** The mark: two peaks holding a dot. The dot is water while any agent runs. */
@Composable
fun Mark(running: Boolean, modifier: Modifier = Modifier) {
    val colors = Zh.colors
    val dot by animateColorAsState(if (running) colors.water else colors.textMuted)
    val ink = colors.text
    Canvas(modifier.size(22.dp)) {
        scale(size.width / 24, Offset.Zero) {
            val peaks = Path().apply {
                moveTo(2f, 19f)
                lineTo(8.5f, 7.5f)
                lineTo(12f, 13.5f)
                lineTo(15.5f, 6f)
                lineTo(22f, 19f)
            }
            drawPath(peaks, ink, style = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(dot, 1.7f, Offset(12f, 7.2f))
        }
    }
}

/** The company, search, a note, and everything that is not at the bottom. Over Today it says which day is read. */
@Composable
internal fun TopOfApp(here: Here, cover: TopCover? = null) = TopSurface(color = if (cover?.clear == true) Color.Transparent else Zh.colors.page) {
    BarScale {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 2.dp), Arrangement.spacedBy(0.dp), Alignment.CenterVertically) {
            CompanyButton(here, Modifier.weight(1f))
            cover?.day?.let { Text(it, Modifier.padding(horizontal = 6.dp), Zh.type.cardTitle, maxLines = 1) }
            val ink = Zh.colors.textSecondary
            IconButton(Lucide.Search, "Search workspace", color = ink, size = 20.dp) { here.go(SearchRoute) }
            IconButton(Lucide.NotebookPen, "Capture", color = ink, size = 20.dp) { here.go(CaptureRoute) }
            MoreButton(here)
        }
    }
}

/** "AR" for "Acme Robotics", "A" for "Acme". */
internal fun companyInitials(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "?" }

@Composable
fun RenameCompany(here: Here, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(here.company.name) }
    val work = rememberWork()
    Sheet(
        "Rename company", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton(if (work.busy) "Saving…" else "Save name", enabled = !work.busy && name.isNotBlank()) {
                work.run {
                    here.api.rename(name.trim())
                    onClose()
                }
            }
        },
    ) {
        Field("Company name", error = if (name.isBlank()) "Company name is required." else null) { Input(name, { name = it }, "Company name", enabled = !work.busy) }
    }
}
